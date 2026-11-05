package de.niconagel.coremod.client;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ContentSyncTest {

    private final Path game = Path.of("game").toAbsolutePath();

    @Test
    void pfadImSpielordner() throws IOException {
        assertEquals(game.resolve("resourcepacks/X.zip"), ContentSync.target(game, "resourcepacks/X.zip"));
        assertEquals(game.resolve("config/a.toml"), ContentSync.target(game, "config/./a.toml"));
    }

    @Test
    void pfadAusserhalbAbgelehnt() {
        assertThrows(IOException.class, () -> ContentSync.target(game, "../evil.jar"));
        assertThrows(IOException.class, () -> ContentSync.target(game, "config/../../evil.jar"));
        assertThrows(IOException.class, () -> ContentSync.target(game, game.getRoot().resolve("evil.jar").toString()));
        assertThrows(IOException.class, () -> ContentSync.target(game, ""));
    }
}
