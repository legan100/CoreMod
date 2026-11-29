package de.niconagel.coremod.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Hält Contentpacks (z.B. resourcepacks/) und Configs aktuell: die Liste der Website holen und alles laden,
 * dessen sha256 nicht zur lokalen Datei passt. Läuft im Hintergrund, der {@link Startbildschirm} zeigt den Fortschritt.
 * <p>
 * Unter Windows lassen sich offene Dateien (aktive Resourcepacks) nicht ersetzen: die landen in {@link #STAGING}
 * und werden beim nächsten Start übernommen, bevor Minecraft sie öffnet.
 * <p>
 * Distant Horizons (nur wenn installiert): danach gleicht {@link DhSync#prepare} die LOD-Datenbank mit trainOS ab -
 * vor dem Betreten, solange DH die Datenbank noch nicht offen hat.
 */
final class ContentSync {

    private static final Logger LOGGER = LoggerFactory.getLogger(ContentSync.class);
    static final String SITE = "https://tfs-in-der-blockwelt.themineattack.de";
    private static final URI SITE_URI = URI.create(SITE);
    private static final String API = SITE + "/api/coremod/files";
    private static final String ALLOWED_URL_PREFIX = "/api/coremod/";
    private static final String STAGING = "CoreMod/content-neu";
    private static final String TMP = "CoreMod/content-tmp";
    private static final String DELETE_QUEUE = "CoreMod/content-delete.txt";
    private static final int PARALLEL = 6;
    private static final Set<String> ALLOWED_DIRS = Set.of("config", "contentpacks", "resourcepacks");
    private static final Set<String> ALLOWED_ARCHIVE_DIRS = Set.of("contentpacks", "resourcepacks");
    private static final Set<String> ALLOWED_ASSET_EXTENSIONS = Set.of(
            ".json", ".mcmeta", ".toml", ".properties", ".yaml", ".yml", ".cfg", ".conf", ".txt", ".lang",
            ".obj", ".mtl", ".anim",
            ".png", ".jpg", ".jpeg", ".tga", ".pdn",
            ".ogg", ".wav"
    );
    private static final byte[] SQLITE_MAGIC = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);
    static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    // Fortschritt für den Startbildschirm
    static volatile boolean finished;
    /** Website nicht erreichbar, null = alles gut. */
    static volatile String error;
    static volatile int filesTotal;
    static final AtomicInteger filesDone = new AtomicInteger();
    static final AtomicInteger failed = new AtomicInteger();
    static final AtomicLong bytesLoaded = new AtomicLong();
    /** Etwas wurde ersetzt: Resourcepacks neu laden. */
    static volatile boolean changed;
    /** Etwas war gesperrt und gilt erst nach einem Neustart. */
    static volatile boolean restartNeeded;
    /** Distant-Horizons-Abgleich: was gerade passiert (null = nichts), Fortschritt in Abschnitten bzw. Bytes. */
    static volatile String dhPhase;
    static volatile long dhTotal;
    static final AtomicLong dhDone = new AtomicLong();

    private ContentSync() {
    }

    /** Im Mod-Konstruktor: Liegengebliebenes übernehmen, dann im Hintergrund synchronisieren. */
    static void start() {
        Path gameDir = FMLPaths.GAMEDIR.get();
        installStaged(gameDir);
        boolean dh = ModList.get().isLoaded("distanthorizons");
        Thread thread = new Thread(() -> run(gameDir, dh), "CoreMod-ContentSync");
        thread.setDaemon(true);
        thread.start();
    }

    static void installStaged(Path gameDir) {
        try {
            deleteFiles(gameDir.resolve(TMP));
            deletePendingContentPacks(gameDir);
            Path staging = gameDir.resolve(STAGING);
            if (!Files.isDirectory(staging)) return;
            try (Stream<Path> files = Files.walk(staging)) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    try {
                        Path target = target(gameDir, staging.relativize(file).toString());
                        validateDownloadedContent(file, target);
                        Files.createDirectories(target.getParent());
                        Files.move(file, target, StandardCopyOption.REPLACE_EXISTING);
                    } catch (IOException e) {
                        LOGGER.warn("[CoreMod] Vorgemerkte Datei {} nicht übernommen", file, e);
                    }
                }
            }
        } catch (IOException e) {
            LOGGER.warn("[CoreMod] Vorgemerkte Inhalte nicht übernommen", e);
        }
    }

    private static void deleteFiles(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) Files.delete(file);
        }
    }

    /** Fehler werden nur geloggt: ohne Website geht es mit dem weiter, was schon da ist. */
    private static void run(Path gameDir, boolean dh) {
        try {
            HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(URI.create(API)).timeout(Duration.ofSeconds(10)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());

            JsonObject lists = JsonParser.parseString(response.body()).getAsJsonObject();
            List<JsonObject> files = new ArrayList<>();
            for (String list : new String[]{"contentpacks", "configs"}) {
                if (lists.has(list)) for (JsonElement file : lists.getAsJsonArray(list)) files.add(file.getAsJsonObject());
            }
            filesTotal = files.size();

            ExecutorService pool = Executors.newFixedThreadPool(PARALLEL);
            for (JsonObject file : files) {
                pool.execute(() -> {
                    try {
                        sync(gameDir, file.get("path").getAsString(), file.get("url").getAsString(),
                                file.get("sha256").getAsString(), file.get("size").getAsLong());
                    } catch (Exception e) {
                        failed.incrementAndGet();
                        LOGGER.warn("[CoreMod] Content {} nicht aktualisiert", file.get("path"), e);
                    } finally {
                        filesDone.incrementAndGet();
                    }
                });
            }
            pool.shutdown();
            pool.awaitTermination(Long.MAX_VALUE, TimeUnit.DAYS);
            cleanupOldContentPacks(gameDir, lists);

            if (dh && lists.has("distant_horizons")) {
                try {
                    DhSync.prepare(gameDir, lists.getAsJsonObject("distant_horizons"));
                } catch (Exception | LinkageError e) {
                    LOGGER.warn("[CoreMod] Distant-Horizons-Abgleich fehlgeschlagen, es geht mit dem lokalen Cache weiter", e);
                } finally {
                    dhPhase = null;
                }
            }
        } catch (Exception e) {
            error = "Website nicht erreichbar, es geht mit den vorhandenen Inhalten weiter.";
            LOGGER.warn("[CoreMod] Content-Liste nicht abrufbar, nutze lokale Dateien", e);
        } finally {
            finished = true;
        }
    }

    private static void sync(Path gameDir, String path, String url, String sha256, long size) throws IOException, InterruptedException {
        Path target = target(gameDir, path);
        if (Files.isRegularFile(target) && Files.size(target) == size && sha256(target).equalsIgnoreCase(sha256)) return;

        Path tmp = download(gameDir, url, sha256, bytesLoaded);
        try {
            validateDownloadedContent(tmp, target);
            Files.createDirectories(target.getParent());
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                changed = true;
            } catch (FileSystemException inUse) {
                Path staged = target(gameDir.resolve(STAGING), path);
                Files.createDirectories(staged.getParent());
                Files.move(tmp, staged, StandardCopyOption.REPLACE_EXISTING);
                restartNeeded = true;
            }
            LOGGER.info("[CoreMod] Content aktualisiert: {}", path);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /**
     * Löscht veraltete Contentpack-ZIPs in {@code contentpacks/}, sobald alle aktuell gelisteten
     * Contentpack-ZIPs lokal oder vorgemerkt vorhanden sind. Unterordner wie {@code blockstate/} bleiben unberührt.
     */
    static void cleanupOldContentPacks(Path gameDir, JsonObject lists) {
        if (lists == null || !lists.has("contentpacks") || !lists.get("contentpacks").isJsonArray()) return;

        Path root = gameDir.toAbsolutePath().normalize();
        Path stagingRoot = root.resolve(STAGING);
        Set<Path> expectedZips = new LinkedHashSet<>();
        Set<Path> expectedDirs = new LinkedHashSet<>();

        for (JsonElement element : lists.getAsJsonArray("contentpacks")) {
            if (!element.isJsonObject()) continue;
            JsonObject entry = element.getAsJsonObject();
            if (!entry.has("path") || entry.get("path").isJsonNull()) continue;
            try {
                Path target = target(root, entry.get("path").getAsString());
                if (isContentPackZip(root, target)) {
                    expectedZips.add(target);
                    expectedDirs.add(target.getParent());
                }
            } catch (IOException e) {
                LOGGER.warn("[CoreMod] Ungültiger Contentpack-Pfad bei Bereinigung: {}", entry.get("path"), e);
            }
        }

        if (expectedZips.isEmpty()) return;

        for (Path expected : expectedZips) {
            Path staged = stagingRoot.resolve(root.relativize(expected));
            if (!Files.isRegularFile(expected) && !Files.isRegularFile(staged)) {
                return;
            }
        }

        List<String> pendingDeletes = new ArrayList<>();
        for (Path dir : expectedDirs) {
            deleteOutdatedZipsInDir(root, dir, expectedZips, pendingDeletes);

            Path stagedDir = stagingRoot.resolve(root.relativize(dir));
            Set<Path> expectedStaged = expectedZips.stream()
                    .map(p -> stagingRoot.resolve(root.relativize(p)))
                    .collect(Collectors.toSet());
            deleteOutdatedZipsInDir(root, stagedDir, expectedStaged, null);
        }

        if (!pendingDeletes.isEmpty()) {
            queuePendingDeletes(root, pendingDeletes);
        }
    }

    private static void deleteOutdatedZipsInDir(Path gameRoot, Path dir, Set<Path> keepZips,
                                                List<String> pendingDeletes) {
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> entries = Files.list(dir)) {
            for (Path entry : entries.toList()) {
                Path normalized = entry.toAbsolutePath().normalize();
                if (!Files.isRegularFile(normalized)) continue;
                if (!".zip".equals(extension(normalized.getFileName().toString()))) continue;
                if (keepZips.contains(normalized)) continue;

                try {
                    Files.deleteIfExists(normalized);
                    if (pendingDeletes != null) changed = true;
                    LOGGER.info("[CoreMod] Altes Contentpack gelöscht: {}", gameRoot.relativize(normalized));
                } catch (IOException inUse) {
                    if (pendingDeletes != null) {
                        String rel = gameRoot.relativize(normalized).toString().replace('\\', '/');
                        pendingDeletes.add(rel);
                        restartNeeded = true;
                        LOGGER.info("[CoreMod] Altes Contentpack {} gesperrt, wird beim nächsten Start gelöscht", rel);
                    } else {
                        LOGGER.warn("[CoreMod] Vorgemerktes altes Contentpack {} nicht gelöscht", normalized, inUse);
                    }
                }
            }
        } catch (IOException e) {
            LOGGER.warn("[CoreMod] Contentpack-Ordner {} nicht lesbar", dir, e);
        }
    }

    private static void queuePendingDeletes(Path gameRoot, List<String> additions) {
        Path queue = gameRoot.resolve(DELETE_QUEUE);
        try {
            Files.createDirectories(queue.getParent());
            Set<String> lines = new LinkedHashSet<>();
            if (Files.isRegularFile(queue)) {
                Files.readAllLines(queue, StandardCharsets.UTF_8).stream()
                        .map(String::trim)
                        .filter(line -> !line.isEmpty())
                        .forEach(lines::add);
            }
            lines.addAll(additions);
            Files.write(queue, lines, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.warn("[CoreMod] Löschliste {} nicht gespeichert", DELETE_QUEUE, e);
        }
    }

    private static void deletePendingContentPacks(Path gameDir) {
        Path root = gameDir.toAbsolutePath().normalize();
        Path queue = root.resolve(DELETE_QUEUE);
        if (!Files.isRegularFile(queue)) return;
        try {
            List<String> remaining = new ArrayList<>();
            for (String line : Files.readAllLines(queue, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;
                Path target;
                try {
                    target = target(root, trimmed);
                } catch (IOException invalid) {
                    continue;
                }
                if (!isContentPackZip(root, target)) continue;
                try {
                    Files.deleteIfExists(target);
                    LOGGER.info("[CoreMod] Vorgemerktes altes Contentpack gelöscht: {}", trimmed);
                } catch (IOException e) {
                    LOGGER.warn("[CoreMod] Vorgemerktes altes Contentpack {} nicht gelöscht", trimmed, e);
                    remaining.add(trimmed);
                }
            }
            if (remaining.isEmpty()) Files.deleteIfExists(queue);
            else Files.write(queue, remaining, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.warn("[CoreMod] Löschliste {} nicht verarbeitet", DELETE_QUEUE, e);
        }
    }

    private static boolean isContentPackZip(Path gameRoot, Path target) {
        return target.startsWith(gameRoot.resolve("contentpacks"))
                && ".zip".equals(extension(target.getFileName().toString()));
    }

    /** Lädt nach CoreMod/content-tmp und prüft URL sowie sha256; {@code counter} zählt die Bytes für die Fortschrittsanzeige. */
    static Path download(Path gameDir, String url, String sha256, AtomicLong counter) throws IOException, InterruptedException {
        URI uri = verifiedUrl(url);
        Path tmpDir = gameDir.resolve(TMP);
        Files.createDirectories(tmpDir);
        Path tmp = Files.createTempFile(tmpDir, "", ".part");
        try {
            HttpResponse<InputStream> response = HTTP.send(HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(30)).build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            String hash;
            try (InputStream in = response.body(); OutputStream out = Files.newOutputStream(tmp)) {
                if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());
                hash = copy(in, out, counter);
            }
            if (!hash.equalsIgnoreCase(sha256)) throw new IOException("sha256 passt nicht");
            return tmp;
        } catch (IOException | InterruptedException | RuntimeException e) {
            Files.deleteIfExists(tmp);
            throw e;
        }
    }

    /** Antwort von /api/coremod/credits als {Rolle, "Name, Name"}; Rollen ohne Namen fallen weg. */
    static List<String[]> credits(String body) {
        List<String[]> result = new ArrayList<>();
        for (JsonElement element : JsonParser.parseString(body).getAsJsonObject().getAsJsonArray("roles")) {
            JsonObject role = element.getAsJsonObject();
            List<String> names = new ArrayList<>();
            role.getAsJsonArray("names").forEach(name -> names.add(name.getAsString()));
            if (!names.isEmpty()) result.add(new String[]{role.get("role").getAsString(), String.join(", ", names)});
        }
        return result;
    }

    /** Erlaubt nur HTTPS-URLs unseres eigenen CoreMod-API-Endpunkts. */
    static URI verifiedUrl(String url) throws IOException {
        if (url == null || url.isBlank()) throw new IOException("Leere URL");
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new IOException("Ungültige URL: " + url, e);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || uri.getRawUserInfo() != null
                || !SITE_URI.getHost().equalsIgnoreCase(uri.getHost())
                || uri.getPort() != SITE_URI.getPort()
                || uri.getPath() == null
                || !uri.getPath().startsWith(ALLOWED_URL_PREFIX)) {
            throw new IOException("Nicht erlaubte Download-URL: " + url);
        }
        return uri;
    }

    /**
     * Pfad der Website im Spielordner. Nur erlaubte Content-/Config-Unterordner und nicht ausführbare
     * Dateitypen (Whitelist) werden akzeptiert; nichts darf aus dem Spielordner herauszeigen.
     */
    static Path target(Path gameDir, String path) throws IOException {
        if (path == null || path.isBlank()) throw new IOException("Leerer Pfad");
        Path root = gameDir.toAbsolutePath().normalize();
        Path target = root.resolve(path).normalize();
        if (!target.startsWith(root) || target.equals(root)) throw new IOException("Pfad außerhalb des Spielordners: " + path);
        Path relative = root.relativize(target);
        if (relative.getNameCount() < 2) throw new IOException("Nicht erlaubter Zielpfad: " + path);
        String topDir = relative.getName(0).toString();
        if (!ALLOWED_DIRS.contains(topDir)) throw new IOException("Nicht erlaubter Zielordner: " + path);
        String ext = extension(target.getFileName().toString());
        boolean allowed = ".zip".equals(ext)
                ? ALLOWED_ARCHIVE_DIRS.contains(topDir)
                : ALLOWED_ASSET_EXTENSIONS.contains(ext);
        if (!allowed) throw new IOException("Nicht erlaubter Dateityp: " + path);
        return target;
    }

    /** Prüft nach dem Download den Dateiinhalt passend zur Zielendung (z.B. keine versteckten Jars/Executables). */
    static void validateDownloadedContent(Path file, Path target) throws IOException {
        String ext = extension(target.getFileName().toString());
        if (".zip".equals(ext)) validateZip(file);
        else validateNonBinaryHeader(file);
    }

    private static void validateZip(Path file) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            if (!entries.hasMoreElements()) throw new IOException("Leeres ZIP-Archiv");
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name.isEmpty() || name.startsWith("/") || name.startsWith("\\")
                        || (name.length() >= 2 && name.charAt(1) == ':')) {
                    throw new IOException("Unsicherer ZIP-Eintrag: " + name);
                }
                String[] parts = name.split("[/\\\\]");
                for (String part : parts) {
                    if ("..".equals(part)) throw new IOException("Unsicherer ZIP-Eintrag: " + name);
                }
                String upper = name.toUpperCase(Locale.ROOT);
                if (upper.startsWith("META-INF/") || upper.equals("META-INF")) {
                    throw new IOException("Nicht erlaubter META-INF-Eintrag im ZIP: " + name);
                }
                if (!entry.isDirectory()) {
                    String fileName = parts[parts.length - 1];
                    String ext = extension(fileName);
                    if (!ALLOWED_ASSET_EXTENSIONS.contains(ext)) {
                        throw new IOException("Nicht erlaubter Dateityp im ZIP: " + name);
                    }
                }
            }
        }
    }

    private static void validateNonBinaryHeader(Path file) throws IOException {
        byte[] header = readHeader(file, 4);
        if (header.length >= 2) {
            int b0 = header[0] & 0xFF;
            int b1 = header[1] & 0xFF;
            if ((b0 == 'M' && b1 == 'Z') || (b0 == 'P' && b1 == 'K')) {
                throw new IOException("Unerwarteter Binär-/Archiv-Header in Asset-Datei");
            }
        }
        if (header.length == 4) {
            int b0 = header[0] & 0xFF;
            int b1 = header[1] & 0xFF;
            int b2 = header[2] & 0xFF;
            int b3 = header[3] & 0xFF;
            if ((b0 == 0x7F && b1 == 'E' && b2 == 'L' && b3 == 'F')
                    || (b0 == 0xCA && b1 == 0xFE && b2 == 0xBA && b3 == 0xBE)
                    || (b0 == 0xFE && b1 == 0xED && b2 == 0xFA && (b3 == 0xCE || b3 == 0xCF))
                    || ((b0 == 0xCE || b0 == 0xCF) && b1 == 0xFA && b2 == 0xED && b3 == 0xFE)) {
                throw new IOException("Unerwarteter ausführbarer Header in Asset-Datei");
            }
        }
    }

    /** Prüft, ob die geladene Datei eine gültige SQLite-Datenbank ist. */
    static void validateSqlite(Path file) throws IOException {
        byte[] header = readHeader(file, SQLITE_MAGIC.length);
        if (!Arrays.equals(header, SQLITE_MAGIC)) throw new IOException("Keine gültige SQLite-Datenbank");
    }

    private static byte[] readHeader(Path file, int maxBytes) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return in.readNBytes(maxBytes);
        }
    }

    private static String extension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot <= 0 || dot == fileName.length() - 1) return "";
        return fileName.substring(dot).toLowerCase(Locale.ROOT);
    }

    private static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return copy(in, OutputStream.nullOutputStream(), null);
        }
    }

    /** Kopiert und gibt den sha256 zurück; {@code counter} zählt die Bytes mit. */
    private static String copy(InputStream in, OutputStream out, AtomicLong counter) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        byte[] buffer = new byte[64 * 1024];
        for (int n; (n = in.read(buffer)) > 0; ) {
            digest.update(buffer, 0, n);
            out.write(buffer, 0, n);
            if (counter != null) counter.addAndGet(n);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
