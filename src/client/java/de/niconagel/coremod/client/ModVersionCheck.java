package de.niconagel.coremod.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforgespi.language.IModFileInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Prüft beim Spielstart gegen CurseForge, ob die Hauptmods aktuell sind ({@code tfbw-coremod},
 * {@code modernrailroading}, {@code modernsignals}). Falls nicht, öffnet der {@link Startbildschirm}
 * vor dem Verbinden eine Warnung mit der Option "Nicht erinnern".
 */
final class ModVersionCheck {

    private static final Logger LOGGER = LoggerFactory.getLogger(ModVersionCheck.class);
    private static final String MC_VERSION = "1.21.1";
    private static final String LOADER = "NeoForge";
    private static final Pattern VERSION_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)+)");
    private static final String OPT_OUT_FILE_NAME = "coremod_client-modcheck-aus.txt";

    static final List<ModSpec> MODS = List.of(
            new ModSpec("coremod_client", "TFBW CoreMod", 1782078, "https://www.curseforge.com/minecraft/mc-mods/tfbw-coremod"),
            new ModSpec("modernrailroading", "ModernRailroading", 1782072, "https://www.curseforge.com/minecraft/mc-mods/modernrailroading"),
            new ModSpec("modernsignals", "ModernSignals", 1782075, "https://www.curseforge.com/minecraft/mc-mods/modernsignals")
    );

    record ModSpec(String modId, String displayName, int curseForgeId, String url) {
        String apiUrl() {
            return "https://www.curseforge.com/api/v1/mods/" + curseForgeId + "/files?pageSize=20";
        }
    }

    record OutdatedMod(ModSpec spec, String installed, String latest) {
    }

    static volatile boolean finished;
    private static volatile List<OutdatedMod> outdated = List.of();

    private ModVersionCheck() {
    }

    private static Path optOutFile() {
        return FMLPaths.CONFIGDIR.get().resolve(OPT_OUT_FILE_NAME);
    }

    static void start() {
        if (isOptedOut(optOutFile())) {
            finished = true;
            return;
        }
        Thread thread = new Thread(ModVersionCheck::run, "CoreMod-ModVersionCheck");
        thread.setDaemon(true);
        thread.start();
    }

    static List<OutdatedMod> outdated() {
        return outdated;
    }

    static boolean needsWarning() {
        return !outdated.isEmpty() && !isOptedOut(optOutFile());
    }

    static void dismissForever() {
        dismissForever(optOutFile());
    }

    static void dismissForever(Path optOutFile) {
        try {
            Files.createDirectories(optOutFile.getParent());
            Files.writeString(optOutFile, "disabled\n");
        } catch (IOException e) {
            LOGGER.warn("[CoreMod] Mod-Check-Einstellung nicht gespeichert", e);
        }
    }

    static boolean isOptedOut(Path optOutFile) {
        return Files.exists(optOutFile);
    }

    static boolean isUpdateCheckEnabled() {
        return !isOptedOut(optOutFile());
    }

    static void setUpdateCheckEnabled(boolean enabled) {
        Path file = optOutFile();
        if (enabled) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                LOGGER.warn("[CoreMod] Mod-Check-Einstellung nicht gespeichert", e);
            }
        } else {
            dismissForever(file);
        }
    }

    private static void run() {
        try {
            IModFileInfo self = ModList.get().getModFileById(CoremodClient.MOD_ID);
            if (self == null || !Files.isRegularFile(self.getFile().getFilePath())) {
                // Dev-Umgebung (Klassenordner statt Jar): nicht prüfen
                return;
            }

            List<CompletableFuture<OutdatedMod>> checks = new ArrayList<>();
            for (ModSpec spec : MODS) {
                checks.add(CompletableFuture.supplyAsync(() -> checkOne(spec)));
            }
            List<OutdatedMod> found = new ArrayList<>();
            for (CompletableFuture<OutdatedMod> check : checks) {
                OutdatedMod result = check.join();
                if (result != null) found.add(result);
            }
            outdated = List.copyOf(found);
        } catch (Exception e) {
            LOGGER.warn("[CoreMod] Mod-Versionsprüfung fehlgeschlagen", e);
        } finally {
            finished = true;
        }
    }

    private static OutdatedMod checkOne(ModSpec spec) {
        try {
            String latest = fetchLatestVersion(spec);
            if (latest == null) return null;

            String installed = installedVersion(spec.modId());
            if (installed == null) {
                return new OutdatedMod(spec, "nicht installiert", latest);
            }
            if (compareVersions(installed, latest) < 0) {
                return new OutdatedMod(spec, installed, latest);
            }
            return null;
        } catch (Exception e) {
            LOGGER.warn("[CoreMod] Version für {} nicht prüfbar ({})", spec.displayName(), e.toString());
            return null;
        }
    }

    private static String installedVersion(String modId) {
        IModFileInfo fileInfo = ModList.get().getModFileById(modId);
        if (fileInfo == null) return null;
        Path path = fileInfo.getFile().getFilePath();
        if (Files.isRegularFile(path)) {
            String fromName = extractVersion(path.getFileName().toString());
            if (fromName != null) return fromName;
        }
        if (!fileInfo.getMods().isEmpty()) {
            return extractVersion(fileInfo.getMods().getFirst().getVersion().toString());
        }
        return null;
    }

    private static String fetchLatestVersion(ModSpec spec) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(spec.apiUrl()))
                .timeout(Duration.ofSeconds(6))
                .header("User-Agent", "CoreMod/" + CoremodClient.MOD_ID)
                .build();
        HttpResponse<String> response = ContentSync.HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());
        return parseLatestVersion(response.body());
    }

    /** Liest die neueste kompatible Client-Version (1.21.1, NeoForge) aus der CurseForge-Antwort. */
    static String parseLatestVersion(String body) {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        JsonArray files = root.getAsJsonArray("data");
        if (files == null || files.isEmpty()) return null;

        String bestRelease = null;
        String bestAny = null;
        for (JsonElement element : files) {
            JsonObject file = element.getAsJsonObject();
            if (!isCompatibleClientFile(file)) continue;
            String version = versionFromFile(file);
            if (version == null) continue;

            if (bestAny == null || compareVersions(bestAny, version) < 0) {
                bestAny = version;
            }
            int releaseType = file.has("releaseType") && !file.get("releaseType").isJsonNull()
                    ? file.get("releaseType").getAsInt() : 1;
            if (releaseType == 1 && (bestRelease == null || compareVersions(bestRelease, version) < 0)) {
                bestRelease = version;
            }
        }
        return bestRelease != null ? bestRelease : bestAny;
    }

    private static boolean isCompatibleClientFile(JsonObject file) {
        if (file.has("status") && !file.get("status").isJsonNull() && file.get("status").getAsInt() != 4) {
            return false;
        }
        if (file.has("isCompatibleWithClient") && !file.get("isCompatibleWithClient").isJsonNull()
                && !file.get("isCompatibleWithClient").getAsBoolean()) {
            return false;
        }
        if (file.has("fileName") && !file.get("fileName").isJsonNull()) {
            String fileName = file.get("fileName").getAsString().toLowerCase(Locale.ROOT);
            if (fileName.endsWith("-server.jar") || fileName.contains("-server.")) return false;
        }
        if (!file.has("gameVersions") || !file.get("gameVersions").isJsonArray()) return false;
        boolean hasMc = false;
        boolean hasLoader = false;
        for (JsonElement v : file.getAsJsonArray("gameVersions")) {
            String s = v.getAsString();
            if (MC_VERSION.equals(s)) hasMc = true;
            if (LOADER.equalsIgnoreCase(s)) hasLoader = true;
        }
        return hasMc && hasLoader;
    }

    private static String versionFromFile(JsonObject file) {
        if (file.has("fileName") && !file.get("fileName").isJsonNull()) {
            String fromName = extractVersion(file.get("fileName").getAsString());
            if (fromName != null) return fromName;
        }
        if (file.has("displayName") && !file.get("displayName").isJsonNull()) {
            return extractVersion(file.get("displayName").getAsString());
        }
        return null;
    }

    /** Extrahiert die Mod-Version aus Dateinamen/Anzeigenamen (überspringt die MC-Version 1.21.1). */
    static String extractVersion(String text) {
        if (text == null || text.isBlank()) return null;
        Matcher matcher = VERSION_PATTERN.matcher(text);
        String fallback = null;
        while (matcher.find()) {
            String candidate = matcher.group(1);
            if (MC_VERSION.equals(candidate)) {
                fallback = candidate;
                continue;
            }
            return candidate;
        }
        return fallback;
    }

    static int compareVersions(String a, String b) {
        String[] pa = a.split("\\.");
        String[] pb = b.split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = i < pa.length ? parseIntSafe(pa[i]) : 0;
            int vb = i < pb.length ? parseIntSafe(pb[i]) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    private static int parseIntSafe(String part) {
        try {
            return Integer.parseInt(part);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
