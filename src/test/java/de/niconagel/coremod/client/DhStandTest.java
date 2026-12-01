package de.niconagel.coremod.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DhStandTest {

    private static DhStand.Dim dim(int snapshot, long seq) {
        DhStand.Dim d = new DhStand.Dim();
        d.snapshot = snapshot;
        d.seq = seq;
        return d;
    }

    @Test
    void startpaketNurOhneCache() {
        // kein Startpaket auf trainOS: nie
        assertFalse(DhStand.needsSnapshot(false, dim(0, 0), 0, 0));
        // kein eigener Cache oder Stand ungültig: laden
        assertTrue(DhStand.needsSnapshot(false, dim(3, 50), 4, 0));
        assertTrue(DhStand.needsSnapshot(true, dim(3, -1), 4, 0));
        // eigener Cache da: nie ersetzen, sondern kombinieren - egal wie weit zurück
        assertFalse(DhStand.needsSnapshot(true, dim(0, 0), 4, 0));
        assertFalse(DhStand.needsSnapshot(true, dim(3, 50), 4, 0));
        // nur wenn trainOS es erzwingt
        assertTrue(DhStand.needsSnapshot(true, dim(3, 50), 4, 4));
    }

    @Test
    void abschnittWieDh() throws IOException {
        byte[][] blobs = {{1}, {2, 2}, {}, {3}, {4}, {5}, {6}, {7, 7, 7}};
        for (int[] pos : new int[][]{{0, 0, 0}, {0, -1, -1}, {3, -468750, 468750}, {8, 123, -77}}) {
            DhStand.Row row = new DhStand.Row(pos[0], pos[1], pos[2], -5, blobs, (byte) 2, (byte) 4, 1000L, 900L);
            byte[] dto = row.toDto();
            // pos wie DhSectionPos.encode: Detailstufe = DB-Stufe + 6
            assertEquals(DhStand.sectionPos(pos[0] + 6, pos[1], pos[2]), java.nio.ByteBuffer.wrap(dto).getLong());
            DhStand.Row back = DhStand.Row.fromDto(dto);
            assertEquals(List.of(pos[0], pos[1], pos[2], -5, 1000L, 900L),
                    List.of(back.level(), back.x(), back.z(), back.checksum(), back.lastModified(), back.created()));
            for (int i = 0; i < blobs.length; i++) assertArrayEquals(blobs[i], back.blobs()[i]);
        }
        assertEquals(0x0000_0010_0000_0106L, DhStand.sectionPos(6, 1, 1));
        assertThrows(IOException.class, () -> DhStand.Row.fromDto(new byte[10]));
    }

    @Test
    void tfdhPaket() throws IOException {
        List<byte[]> sections = List.of(new byte[]{1, 2, 3}, new byte[0], new byte[]{9});
        byte[] batch = DhStand.writeBatch(sections);
        List<byte[]> back = DhStand.readBatch(batch);
        assertEquals(3, back.size());
        for (int i = 0; i < 3; i++) assertArrayEquals(sections.get(i), back.get(i));
        assertThrows(IOException.class, () -> DhStand.readBatch(new byte[]{'T', 'F', 'D', 'X', 1, 0, 0, 0, 0}));
        assertThrows(IOException.class, () -> DhStand.readBatch(java.util.Arrays.copyOf(batch, batch.length - 1)));
        assertThrows(IOException.class, () -> DhStand.readBatch(java.util.Arrays.copyOf(batch, batch.length + 1)));
    }

    @Test
    void standUeberlebtNeustart(@TempDir Path dir) {
        Path file = dir.resolve("CoreMod/dh-sync.json");
        DhStand stand = DhStand.load(file);
        stand.markDirty("minecraft:overworld", -3, 7);
        stand.markDirty("minecraft:overworld", 5, -1);
        stand.installed("minecraft:overworld", 2, 40);   // speichert
        stand.uploaded("minecraft:the_nether", 777);
        List<Long> taken = stand.takeDirty("minecraft:overworld", 1);
        assertEquals(List.of(DhStand.pack(-3, 7)), taken);
        assertEquals(-3, DhStand.x(taken.getFirst()));
        assertEquals(7, DhStand.z(taken.getFirst()));
        stand.giveBack("minecraft:overworld", taken);
        stand.save();

        DhStand again = DhStand.load(file);
        DhStand.Dim d = again.dim("minecraft:overworld");
        assertEquals(2, d.snapshot);
        assertEquals(40, d.seq);
        assertEquals(2, d.dirty.size());
        assertTrue(d.dirty.contains(DhStand.pack(5, -1)));
        assertEquals(java.util.Set.of("minecraft:overworld"), again.dimensionsWithDirty());
        assertEquals(777, again.dim("minecraft:the_nether").watermark);
    }
}
