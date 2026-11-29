package de.niconagel.coremod.client;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContentSyncTest {

    private final Path game = Path.of("game").toAbsolutePath();

    @Test
    void pfadImSpielordner() throws IOException {
        assertEquals(game.resolve("resourcepacks/X.zip"), ContentSync.target(game, "resourcepacks/X.zip"));
        assertEquals(game.resolve("contentpacks/modernsignals/cp.zip"), ContentSync.target(game, "contentpacks/modernsignals/cp.zip"));
        assertEquals(game.resolve("config/a.toml"), ContentSync.target(game, "config/./a.toml"));
        assertEquals(game.resolve("config/ModernRailroading/TFBWTrains/pack.mcmeta"),
                ContentSync.target(game, "config/ModernRailroading/TFBWTrains/pack.mcmeta"));
        assertEquals(game.resolve("config/ModernRailroading/TFBWTrains/models/a.obj"),
                ContentSync.target(game, "config/ModernRailroading/TFBWTrains/models/a.obj"));
    }

    @Test
    void pfadAusserhalbOderNichtErlaubtAbgelehnt() {
        assertThrows(IOException.class, () -> ContentSync.target(game, "../evil.jar"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "config/../../evil.jar"));
        assertThrows(IOException.class, () -> ContentSync.target(game, game.getRoot().resolve("evil.jar").toString()));
        assertThrows(IOException.class, () -> ContentSync.target(game, ""));

        // Nur erlaubte Zielordner
        assertThrows(IOException.class, () -> ContentSync.target(game, "mods/evil.jar"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "mods/some.json"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "libraries/lib.json"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "CoreMod/dh-sync.json"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "options.txt"));

        // Nur erlaubte Dateitypen (Whitelist)
        assertThrows(IOException.class, () -> ContentSync.target(game, "config/evil.jar"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "config/EVIL.JAR"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "contentpacks/evil.jar"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "resourcepacks/evil.jar"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "config/evil.exe"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "config/evil.dll"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "config/evil.class"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "config/evil.bat"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "config/evil.sh"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "config/evil.ps1"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "config/pack.zip"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "config/ModernRailroading/ohneEndung"));
    }

    @Test
    void urlWhitelist() throws IOException {
        assertEquals(
                "https://tfs-in-der-blockwelt.themineattack.de/api/coremod/contentpacks/1/pack.mcmeta",
                ContentSync.verifiedUrl("https://tfs-in-der-blockwelt.themineattack.de/api/coremod/contentpacks/1/pack.mcmeta").toString());
        assertEquals(
                "https://tfs-in-der-blockwelt.themineattack.de/api/coremod/dh/80/DistantHorizons.sqlite",
                ContentSync.verifiedUrl("https://tfs-in-der-blockwelt.themineattack.de/api/coremod/dh/80/DistantHorizons.sqlite").toString());

        assertThrows(IOException.class, () -> ContentSync.verifiedUrl("http://tfs-in-der-blockwelt.themineattack.de/api/coremod/files"));
        assertThrows(IOException.class, () -> ContentSync.verifiedUrl("https://evil.example.com/api/coremod/files"));
        assertThrows(IOException.class, () -> ContentSync.verifiedUrl("https://tfs-in-der-blockwelt.themineattack.de/other/evil.jar"));
        assertThrows(IOException.class, () -> ContentSync.verifiedUrl("https://evil@tfs-in-der-blockwelt.themineattack.de/api/coremod/files"));
        assertThrows(IOException.class, () -> ContentSync.verifiedUrl("file:///tmp/evil.jar"));
        assertThrows(IOException.class, () -> ContentSync.verifiedUrl(""));
    }

    @Test
    void inhaltPruefungZip(@TempDir Path dir) throws IOException {
        Path goodZip = writeZip(dir.resolve("good.zip"), "pack.mcmeta", "{\"pack\":{}}".getBytes(StandardCharsets.UTF_8));
        ContentSync.validateDownloadedContent(goodZip, game.resolve("contentpacks/modernsignals/good.zip"));

        Path jarAsZip = writeZip(dir.resolve("bad-class.zip"), "de/evil/Main.class", new byte[]{(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE});
        assertThrows(IOException.class, () -> ContentSync.validateDownloadedContent(jarAsZip, game.resolve("contentpacks/bad-class.zip")));

        Path manifestZip = writeZip(dir.resolve("manifest.zip"), "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n".getBytes(StandardCharsets.UTF_8));
        assertThrows(IOException.class, () -> ContentSync.validateDownloadedContent(manifestZip, game.resolve("resourcepacks/manifest.zip")));

        Path nestedJarZip = writeZip(dir.resolve("nested.zip"), "assets/evil.jar", new byte[]{0x50, 0x4B, 0x03, 0x04});
        assertThrows(IOException.class, () -> ContentSync.validateDownloadedContent(nestedJarZip, game.resolve("contentpacks/nested.zip")));

        Path traversalZip = writeZip(dir.resolve("slip.zip"), "../evil.png", new byte[]{1, 2, 3});
        assertThrows(IOException.class, () -> ContentSync.validateDownloadedContent(traversalZip, game.resolve("contentpacks/slip.zip")));
    }

    @Test
    void inhaltPruefungAssetUndSqlite(@TempDir Path dir) throws IOException {
        Path goodJson = dir.resolve("good.json");
        Files.writeString(goodJson, "{\"ok\":true}");
        ContentSync.validateDownloadedContent(goodJson, game.resolve("config/ModernRailroading/good.json"));

        Path disguisedJar = dir.resolve("fake.png");
        Files.write(disguisedJar, new byte[]{0x50, 0x4B, 0x03, 0x04, 0x14, 0x00});
        assertThrows(IOException.class, () -> ContentSync.validateDownloadedContent(disguisedJar, game.resolve("config/fake.png")));

        Path disguisedExe = dir.resolve("fake2.png");
        Files.write(disguisedExe, new byte[]{'M', 'Z', 0x00, 0x00});
        assertThrows(IOException.class, () -> ContentSync.validateDownloadedContent(disguisedExe, game.resolve("config/fake2.png")));

        Path disguisedClass = dir.resolve("fake.json");
        Files.write(disguisedClass, new byte[]{(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE});
        assertThrows(IOException.class, () -> ContentSync.validateDownloadedContent(disguisedClass, game.resolve("config/fake.json")));

        Path goodSqlite = dir.resolve("dh.sqlite");
        Files.write(goodSqlite, "SQLite format 3\0extra".getBytes(StandardCharsets.US_ASCII));
        ContentSync.validateSqlite(goodSqlite);

        Path badSqlite = dir.resolve("bad.sqlite");
        Files.write(badSqlite, new byte[]{0x50, 0x4B, 0x03, 0x04});
        assertThrows(IOException.class, () -> ContentSync.validateSqlite(badSqlite));
    }

    @Test
    void loeschtAltesContentpackZipAberBehaeltBlockstateOrdner(@TempDir Path gameDir) throws IOException {
        Path contentpacks = gameDir.resolve("contentpacks");
        Path blockstateDir = contentpacks.resolve("blockstate");
        Files.createDirectories(blockstateDir);
        Path blockstateFile = blockstateDir.resolve("signal.json");
        Files.writeString(blockstateFile, "{}");

        Path oldZip = writeZip(contentpacks.resolve("ModernSignals-1.0.0.zip"), "pack.mcmeta", "{}".getBytes(StandardCharsets.UTF_8));
        Path newZip = writeZip(contentpacks.resolve("ModernSignals-1.1.0.zip"), "pack.mcmeta", "{}".getBytes(StandardCharsets.UTF_8));
        Path unrelatedFile = contentpacks.resolve("notes.txt");
        Files.writeString(unrelatedFile, "keep");

        var lists = JsonParser.parseString("""
                {
                  "contentpacks": [
                    {"path": "contentpacks/ModernSignals-1.1.0.zip", "url": "https://example.invalid/a", "sha256": "0", "size": 1}
                  ]
                }
                """).getAsJsonObject();

        ContentSync.cleanupOldContentPacks(gameDir, lists);

        assertFalse(Files.exists(oldZip));
        assertTrue(Files.exists(newZip));
        assertTrue(Files.isDirectory(blockstateDir));
        assertTrue(Files.exists(blockstateFile));
        assertTrue(Files.exists(unrelatedFile));
    }

    @Test
    void behaeltAltesContentpackWennNeuesFehlt(@TempDir Path gameDir) throws IOException {
        Path contentpacks = gameDir.resolve("contentpacks");
        Files.createDirectories(contentpacks);
        Path oldZip = writeZip(contentpacks.resolve("ModernSignals-1.0.0.zip"), "pack.mcmeta", "{}".getBytes(StandardCharsets.UTF_8));

        var lists = JsonParser.parseString("""
                {
                  "contentpacks": [
                    {"path": "contentpacks/ModernSignals-1.1.0.zip", "url": "https://example.invalid/a", "sha256": "0", "size": 1}
                  ]
                }
                """).getAsJsonObject();

        ContentSync.cleanupOldContentPacks(gameDir, lists);

        assertTrue(Files.exists(oldZip));
    }

    @Test
    void vorgemerkteLoeschungWirdBeimStartAusgefuehrt(@TempDir Path gameDir) throws IOException {
        Path contentpacks = gameDir.resolve("contentpacks");
        Path blockstateDir = contentpacks.resolve("blockstate");
        Files.createDirectories(blockstateDir);
        Path oldZip = writeZip(contentpacks.resolve("ModernSignals-1.0.0.zip"), "pack.mcmeta", "{}".getBytes(StandardCharsets.UTF_8));
        Path newZip = writeZip(contentpacks.resolve("ModernSignals-1.1.0.zip"), "pack.mcmeta", "{}".getBytes(StandardCharsets.UTF_8));

        Path queue = gameDir.resolve("CoreMod/content-delete.txt");
        Files.createDirectories(queue.getParent());
        Files.writeString(queue, "contentpacks/ModernSignals-1.0.0.zip\ncontentpacks/blockstate\n../evil.zip\n");

        ContentSync.installStaged(gameDir);

        assertFalse(Files.exists(oldZip));
        assertTrue(Files.exists(newZip));
        assertTrue(Files.isDirectory(blockstateDir));
        assertFalse(Files.exists(queue));
    }

    private static Path writeZip(Path path, String entryName, byte[] data) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(path))) {
            out.putNextEntry(new ZipEntry(entryName));
            out.write(data);
            out.closeEntry();
        }
        return path;
    }
}
