package de.niconagel.coremod.permission;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildZonesTest {

    private static final ResourceKey<Level> OVERWORLD = ResourceKey.create(
            Registries.DIMENSION, ResourceLocation.withDefaultNamespace("overworld"));
    private static final ResourceKey<Level> NETHER = ResourceKey.create(
            Registries.DIMENSION, ResourceLocation.withDefaultNamespace("the_nether"));

    @TempDir
    Path tempDir;

    @Test
    void multiRectangleZoneAllowsOnlyInsideExactBlockCoordinates() throws Exception {
        Path file = tempDir.resolve("buildzones.json");
        BuildZones.load(file);

        UUID builder = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();

        // L-förmige Zone aus zwei Rechtecken (Reihenfolge der Ecken egal)
        BuildZones.Zone zone = BuildZones.create(
                file,
                "Bahnhof",
                "minecraft:overworld",
                List.of(builder),
                List.of(
                        BuildZones.Box.of(10, 20, 0, 10),
                        BuildZones.Box.of(11, 10, 25, 14)
                )
        );

        assertEquals("Bahnhof", zone.name());
        assertEquals(2, zone.boxes().size());

        assertTrue(BuildZones.allows(OVERWORLD, new BlockPos(0, 64, 10), builder));
        assertTrue(BuildZones.allows(OVERWORLD, new BlockPos(10, -30, 20), builder));
        assertTrue(BuildZones.allows(OVERWORLD, new BlockPos(25, 120, 14), builder));

        // Knapp außerhalb
        assertFalse(BuildZones.allows(OVERWORLD, new BlockPos(-1, 64, 10), builder));
        assertFalse(BuildZones.allows(OVERWORLD, new BlockPos(11, 64, 15), builder));
        assertFalse(BuildZones.allows(OVERWORLD, new BlockPos(26, 64, 14), builder));

        // Falsche Dimension / falscher Spieler
        assertFalse(BuildZones.allows(NETHER, new BlockPos(5, 64, 12), builder));
        assertFalse(BuildZones.allows(OVERWORLD, new BlockPos(5, 64, 12), stranger));
    }

    @Test
    void cutBoxesSplitsRectangleAndDeletesWhenEmpty() throws Exception {
        Path file = tempDir.resolve("buildzones.json");
        BuildZones.load(file);

        UUID builder = UUID.randomUUID();
        BuildZones.Zone created = BuildZones.create(
                file,
                "Strecke",
                "minecraft:overworld",
                List.of(builder),
                List.of(BuildZones.Box.of(0, 0, 99, 99))
        );

        // Loch in die Mitte schneiden (20..29, 20..29) -> 4 disjunkte Rest-Rechtecke
        BuildZones.Zone afterCut = BuildZones.cutBoxes(file, created.id(), List.of(BuildZones.Box.of(20, 20, 29, 29)));
        assertNotNull(afterCut);
        assertEquals(10_000 - 100, afterCut.totalBlocks());
        assertFalse(BuildZones.allows(OVERWORLD, new BlockPos(25, 64, 25), builder));
        assertTrue(BuildZones.allows(OVERWORLD, new BlockPos(19, 64, 25), builder));
        assertTrue(BuildZones.allows(OVERWORLD, new BlockPos(30, 64, 25), builder));

        // Komplett wegschneiden -> Zone wird entfernt
        BuildZones.Zone deleted = BuildZones.cutBoxes(file, created.id(), List.of(BuildZones.Box.of(-10, -10, 200, 200)));
        assertNull(deleted);
        assertTrue(BuildZones.all().isEmpty());
    }

    @Test
    void addBoxesMergesAdjacentAndHandlesPlayersAndRename() throws Exception {
        Path file = tempDir.resolve("buildzones.json");
        BuildZones.load(file);

        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        BuildZones.Zone created = BuildZones.create(
                file,
                "Alt",
                "minecraft:overworld",
                List.of(p1),
                List.of(BuildZones.Box.of(0, 0, 9, 9))
        );

        // Nahtlos angrenzendes Rechteck (10..19, 0..9) verschmilzt zu einem einzigen [0..19, 0..9]
        BuildZones.Zone extended = BuildZones.addBoxes(file, created.id(), List.of(BuildZones.Box.of(10, 0, 19, 9)));
        assertEquals(1, extended.boxes().size());
        assertEquals(new BuildZones.Box(0, 0, 19, 9), extended.boxes().get(0));

        BuildZones.rename(file, created.id(), "Neu");
        BuildZones.addPlayers(file, created.id(), List.of(p2));
        assertTrue(BuildZones.allows(OVERWORLD, new BlockPos(15, 64, 5), p2));

        BuildZones.removePlayers(file, created.id(), List.of(p1));
        assertFalse(BuildZones.allows(OVERWORLD, new BlockPos(15, 64, 5), p1));
        assertTrue(BuildZones.allows(OVERWORLD, new BlockPos(15, 64, 5), p2));

        // Persistenz prüfen
        BuildZones.load(file);
        assertEquals(1, BuildZones.all().size());
        assertEquals("Neu", BuildZones.all().get(0).name());
        assertEquals(List.of(p2), BuildZones.all().get(0).players());
    }

    @Test
    void migratesLegacyChunkFormatAutomatically() throws Exception {
        Path file = tempDir.resolve("buildzones.json");
        UUID builder = UUID.randomUUID();
        String legacyJson = """
                {
                  "minecraft:overworld;0;0": ["%s"],
                  "minecraft:overworld;1;0": ["%s"]
                }
                """.formatted(builder, builder);
        Files.writeString(file, legacyJson);

        BuildZones.load(file);

        assertTrue(Files.exists(tempDir.resolve("buildzones.legacy.json")));
        assertEquals(1, BuildZones.all().size());
        BuildZones.Zone migrated = BuildZones.all().get(0);
        // Chunk (0,0) und (1,0) -> Block X 0..31, Z 0..15
        assertEquals(List.of(new BuildZones.Box(0, 0, 31, 15)), migrated.boxes());
        assertTrue(BuildZones.allows(OVERWORLD, new BlockPos(0, 64, 0), builder));
        assertTrue(BuildZones.allows(OVERWORLD, new BlockPos(31, 64, 15), builder));
        assertFalse(BuildZones.allows(OVERWORLD, new BlockPos(32, 64, 15), builder));
    }
}
