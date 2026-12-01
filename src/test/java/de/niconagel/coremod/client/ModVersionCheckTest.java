package de.niconagel.coremod.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModVersionCheckTest {

    @Test
    void extrahiertUndVergleichtVersionen() {
        assertEquals("1.0.10", ModVersionCheck.extractVersion("coremod-1.0.10-client.jar"));
        assertEquals("1.0.3", ModVersionCheck.extractVersion("modernrailroading-1.0.3-client.jar"));
        assertEquals("1.0.10", ModVersionCheck.extractVersion("ModernSignals-1.0.10-client.jar"));
        assertEquals("1.0.3", ModVersionCheck.extractVersion("modernrailroading-1.21.1-1.0.3.jar"));
        assertNull(ModVersionCheck.extractVersion("ohne-version.jar"));

        assertTrue(ModVersionCheck.compareVersions("1.0.9", "1.0.10") < 0);
        assertTrue(ModVersionCheck.compareVersions("1.0.0", "1.0.3") < 0);
        assertTrue(ModVersionCheck.compareVersions("1.0.11", "1.0.10") > 0);
        assertEquals(0, ModVersionCheck.compareVersions("1.0.10", "1.0.10"));
    }

    @Test
    void liestNeuesteKompatibleClientVersionAusCurseForgeAntwort() {
        String json = """
                {
                  "data": [
                    {
                      "displayName": "ModernSignals 2.0.0 Beta",
                      "fileName": "ModernSignals-2.0.0-client.jar",
                      "gameVersions": ["Client", "1.21.1", "NeoForge"],
                      "releaseType": 2,
                      "isCompatibleWithClient": true
                    },
                    {
                      "displayName": "ModernSignals 1.0.11 Server",
                      "fileName": "ModernSignals-1.0.11-server.jar",
                      "gameVersions": ["Server", "1.21.1", "NeoForge"],
                      "releaseType": 1,
                      "isCompatibleWithClient": false
                    },
                    {
                      "displayName": "ModernSignals 1.0.10",
                      "fileName": "ModernSignals-1.0.10-client.jar",
                      "gameVersions": ["Client", "1.21.1", "NeoForge"],
                      "releaseType": 1,
                      "isCompatibleWithClient": true
                    },
                    {
                      "displayName": "ModernSignals 1.0.9",
                      "fileName": "ModernSignals-1.0.9-client.jar",
                      "gameVersions": ["Client", "1.21.1", "NeoForge"],
                      "releaseType": 1,
                      "isCompatibleWithClient": true
                    },
                    {
                      "displayName": "ModernSignals 3.0.0 (1.21.4)",
                      "fileName": "ModernSignals-3.0.0-client.jar",
                      "gameVersions": ["Client", "1.21.4", "NeoForge"],
                      "releaseType": 1,
                      "isCompatibleWithClient": true
                    }
                  ]
                }
                """;

        assertEquals("1.0.10", ModVersionCheck.parseLatestVersion(json));
    }

    @Test
    void speichertNichtErinnernDauerhaft(@TempDir Path dir) {
        Path flag = dir.resolve("coremod_client-modcheck-aus.txt");
        assertFalse(ModVersionCheck.isOptedOut(flag));
        ModVersionCheck.dismissForever(flag);
        assertTrue(ModVersionCheck.isOptedOut(flag));
    }
}
