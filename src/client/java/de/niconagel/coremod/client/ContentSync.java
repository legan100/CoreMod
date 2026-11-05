package de.niconagel.coremod.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

/**
 * Hält Contentpacks (z.B. resourcepacks/) und Configs aktuell: die Liste der Website holen und alles laden,
 * dessen sha256 nicht zur lokalen Datei passt. Läuft im Hintergrund, der {@link Startbildschirm} zeigt den Fortschritt.
 * <p>
 * Unter Windows lassen sich offene Dateien (aktive Resourcepacks) nicht ersetzen: die landen in {@link #STAGING}
 * und werden beim nächsten Start übernommen, bevor Minecraft sie öffnet.
 */
final class ContentSync {

    private static final Logger LOGGER = LoggerFactory.getLogger(ContentSync.class);
    private static final String API = "https://tfs-in-der-blockwelt.themineattack.de/api/coremod/files";
    private static final String STAGING = "CoreMod/content-neu";
    private static final String TMP = "CoreMod/content-tmp";
    private static final int PARALLEL = 6;
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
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

    private ContentSync() {
    }

    /** Im Mod-Konstruktor: Liegengebliebenes übernehmen, dann im Hintergrund synchronisieren. */
    static void start() {
        Path gameDir = FMLPaths.GAMEDIR.get();
        installStaged(gameDir);
        Thread thread = new Thread(() -> run(gameDir), "CoreMod-ContentSync");
        thread.setDaemon(true);
        thread.start();
    }

    private static void installStaged(Path gameDir) {
        try {
            deleteFiles(gameDir.resolve(TMP));
            Path staging = gameDir.resolve(STAGING);
            if (!Files.isDirectory(staging)) return;
            try (Stream<Path> files = Files.walk(staging)) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    Path target = target(gameDir, staging.relativize(file).toString());
                    Files.createDirectories(target.getParent());
                    Files.move(file, target, StandardCopyOption.REPLACE_EXISTING);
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
    private static void run(Path gameDir) {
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

        Path tmpDir = gameDir.resolve(TMP);
        Files.createDirectories(tmpDir);
        Path tmp = Files.createTempFile(tmpDir, "", ".part");
        try {
            HttpResponse<InputStream> response = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(10)).build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            String hash;
            try (InputStream in = response.body(); OutputStream out = Files.newOutputStream(tmp)) {
                if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());
                hash = copy(in, out, bytesLoaded);
            }
            if (!hash.equalsIgnoreCase(sha256)) throw new IOException("sha256 passt nicht");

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

    /** Pfad der Website im Spielordner. Nichts darf aus dem Spielordner herauszeigen. */
    static Path target(Path gameDir, String path) throws IOException {
        Path root = gameDir.toAbsolutePath().normalize();
        Path target = root.resolve(path).normalize();
        if (!target.startsWith(root) || target.equals(root)) throw new IOException("Pfad außerhalb des Spielordners: " + path);
        return target;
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
