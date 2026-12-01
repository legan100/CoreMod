package de.niconagel.coremod.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Eigener Distant-Horizons-Stand je Dimension (CoreMod/dh-stand.json): welches Startpaket liegt, bis zu welcher Änderung
 * von trainOS alles angewendet ist, bis wann die eigene DH-Datenbank hochgeladen ist, und welche im Spiel gebauten
 * Abschnitte noch hochgeladen werden müssen (überlebt Neustarts). Dazu das Übertragungsformat (TFDH, Abschnitt).
 * Ohne DH-Klassen, damit es sich ohne DH testen lässt.
 */
final class DhStand {

    private static final Logger LOGGER = LoggerFactory.getLogger(DhStand.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final byte[] MAGIC = "TFDH".getBytes(StandardCharsets.US_ASCII);
    private static DhStand instance;

    static final class Dim {
        /** ID des installierten Startpakets, 0 = keins. */
        int snapshot;
        /** Änderungen bis hier angewendet; -1 = Stand ungültig, beim nächsten Start Startpaket laden. */
        long seq;
        /** Eigene DH-Datenbank bis zu diesem Zeitpunkt (LastModifiedUnixDateTime) hochgeladen. */
        long watermark;
        /** Eigene geänderte Abschnitte (x << 32 | z), noch nicht hochgeladen. */
        Set<Long> dirty = new LinkedHashSet<>();
    }

    private Map<String, Dim> dims = new HashMap<>();
    private transient Path file;
    private transient boolean changed;

    static synchronized DhStand get() {
        // dh-stand.json statt dh-sync.json (Testversion vom 2026-11-05 hatte eine andere Nummerierung): einmal alles abgleichen
        if (instance == null) instance = load(FMLPaths.GAMEDIR.get().resolve("CoreMod/dh-stand.json"));
        return instance;
    }

    static DhStand load(Path file) {
        DhStand stand = null;
        try {
            if (Files.isRegularFile(file)) stand = GSON.fromJson(Files.readString(file), DhStand.class);
        } catch (IOException | JsonParseException e) {
            LOGGER.warn("[CoreMod] {} unlesbar, fange neu an", file, e);
        }
        if (stand == null || stand.dims == null) stand = new DhStand();
        stand.dims.values().removeIf(d -> d == null);
        stand.dims.values().forEach(d -> { if (d.dirty == null) d.dirty = new LinkedHashSet<>(); });
        stand.file = file;
        return stand;
    }

    synchronized Dim dim(String dimension) {
        return dims.computeIfAbsent(dimension, d -> new Dim());
    }

    synchronized void installed(String dimension, int snapshot, long seq) {
        Dim d = dim(dimension);
        d.snapshot = snapshot;
        d.seq = seq;
        changed = true;
        save();
    }

    synchronized void setSeq(String dimension, long seq) {
        dim(dimension).seq = seq;
        changed = true;
    }

    /** Nach dem Abgleich vor dem Betreten: alles bis {@code watermark} ist oben, offene Einzelstücke damit auch. */
    synchronized void uploaded(String dimension, long watermark) {
        Dim d = dim(dimension);
        d.watermark = watermark;
        d.dirty.clear();
        changed = true;
        save();
    }

    synchronized void markDirty(String dimension, int sectionX, int sectionZ) {
        changed |= dim(dimension).dirty.add(pack(sectionX, sectionZ));
    }

    synchronized boolean isDirty(String dimension, int sectionX, int sectionZ) {
        Dim d = dims.get(dimension);
        return d != null && d.dirty.contains(pack(sectionX, sectionZ));
    }

    /** Nimmt bis zu {@code max} offene Abschnitte heraus; bei Fehlschlag mit {@link #giveBack} zurücklegen. */
    synchronized List<Long> takeDirty(String dimension, int max) {
        List<Long> out = new ArrayList<>();
        Iterator<Long> it = dim(dimension).dirty.iterator();
        while (it.hasNext() && out.size() < max) {
            out.add(it.next());
            it.remove();
        }
        changed |= !out.isEmpty();
        return out;
    }

    synchronized void giveBack(String dimension, List<Long> positions) {
        changed |= dim(dimension).dirty.addAll(positions);
    }

    synchronized Set<String> dimensionsWithDirty() {
        Set<String> out = new LinkedHashSet<>();
        dims.forEach((k, v) -> { if (!v.dirty.isEmpty()) out.add(k); });
        return out;
    }

    /** Schreibt nur, wenn sich etwas geändert hat. */
    synchronized void save() {
        if (!changed) return;
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(this));
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            changed = false;
        } catch (IOException e) {
            LOGGER.warn("[CoreMod] {} nicht gespeichert", file, e);
        }
    }

    static long pack(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    static int x(long packed) {
        return (int) (packed >> 32);
    }

    static int z(long packed) {
        return (int) packed;
    }

    /** TFDH-Paket (wie dh_merge.py): "TFDH", Version 1, Anzahl, je Abschnitt Länge + DH-Netzwerk-Kodierung. */
    static byte[] writeBatch(List<byte[]> sections) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.write(MAGIC);
            out.writeByte(1);
            out.writeInt(sections.size());
            for (byte[] section : sections) {
                out.writeInt(section.length);
                out.write(section);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    static List<byte[]> readBatch(byte[] body) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
        byte[] magic = new byte[4];
        in.readFully(magic);
        if (!Arrays.equals(magic, MAGIC) || in.readByte() != 1) throw new IOException("Kein TFDH-Paket");
        int count = in.readInt();
        if (count < 0 || count > 100_000) throw new IOException("TFDH-Anzahl ungültig");
        List<byte[]> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int n = in.readInt();
            if (n < 0 || n > in.available()) throw new IOException("TFDH-Paket zu kurz");
            byte[] section = new byte[n];
            in.readFully(section);
            out.add(section);
        }
        if (in.available() != 0) throw new IOException("TFDH-Paket zu lang");
        return out;
    }

    /**
     * Startpaket laden? Nur wenn es eins gibt und die eigene Datenbank fehlt (kein Cache, nichts zu kombinieren), der
     * Stand ungültig ist oder trainOS es erzwingt. Sonst werden Änderungen in die vorhandene Datenbank geschrieben.
     */
    static boolean needsSnapshot(boolean fileExists, Dim local, int snapshot, int forceAfter) {
        if (snapshot <= 0) return false;
        return !fileExists || local.seq < 0 || local.snapshot < forceAfter;
    }

    /** DhSectionPos.encode: Detailstufe (Abschnitt, also DB-Stufe + 6), x, z. */
    static long sectionPos(int detail, int x, int z) {
        return (detail & 0x7FL) | ((x & 0xFFFFFFFL) << 8) | ((z & 0xFFFFFFFL) << 36);
    }

    /** Eine Zeile der DH-Tabelle FullData, Blobs in der Reihenfolge von {@link #BLOBS}. */
    record Row(int level, int x, int z, int checksum, byte[][] blobs, byte format, byte compression,
               long lastModified, long created) {

        /** Spalten wie in FullDataSourceV2DTO.encode: Data, Nord, Süd, Ost, West, Generierung, Kompression, Mapping. */
        static final String[] BLOBS = {"Data", "NorthAdjData", "SouthAdjData", "EastAdjData", "WestAdjData",
                "ColumnGenerationStep", "ColumnWorldCompressionMode", "Mapping"};

        /** Wie FullDataSourceV2DTO.encode (Netty, Big Endian). */
        byte[] toDto() {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(bytes)) {
                out.writeLong(sectionPos(level + 6, x, z));
                out.writeInt(checksum);
                for (byte[] blob : blobs) {
                    byte[] b = blob == null ? new byte[0] : blob;
                    out.writeInt(b.length);
                    out.write(b);
                }
                out.writeByte(format);
                out.writeByte(compression);
                out.writeBoolean(false);
                out.writeBoolean(false);
                out.writeBoolean(false);
                out.writeLong(lastModified);
                out.writeLong(created);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return bytes.toByteArray();
        }

        static Row fromDto(byte[] dto) throws IOException {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(dto));
            long pos = in.readLong();
            int checksum = in.readInt();
            byte[][] blobs = new byte[BLOBS.length][];
            for (int i = 0; i < blobs.length; i++) {
                int n = in.readInt();
                if (n < 0 || n > in.available()) throw new IOException("Abschnitt zu kurz");
                blobs[i] = new byte[n];
                in.readFully(blobs[i]);
            }
            byte format = in.readByte(), compression = in.readByte();
            in.readBoolean();
            in.readBoolean();
            in.readBoolean();
            long lastModified = in.readLong(), created = in.readLong();
            if (in.available() != 0) throw new IOException("Abschnitt zu lang");
            int x = (int) (pos >> 8) << 4 >> 4;     // 28 Bit mit Vorzeichen
            int z = (int) (pos >> 36) << 4 >> 4;
            return new Row((int) (pos & 0x7F) - 6, x, z, checksum, blobs, format, compression, lastModified, created);
        }
    }
}
