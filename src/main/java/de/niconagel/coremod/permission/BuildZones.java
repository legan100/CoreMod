package de.niconagel.coremod.permission;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Bauzonen, in denen bestimmte Spieler bauen dürfen. Gilt für alle ohne {@code Permissions.BUILD_ANYWHERE}, z.B. Builder.
 * Gespeichert in CoreMod/buildzones.json als Liste benannter Zonen mit Block-Rechtecken ("von hier bis dort").
 * Eine Zone kann beliebig viele Rechtecke enthalten (L-Formen, diagonale Korridore, getrennte Teilflächen).
 */
public final class BuildZones {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = Path.of("CoreMod/buildzones.json");
    private static final Type ZONE_LIST_TYPE = new TypeToken<List<Zone>>() {}.getType();
    private static final Type LEGACY_MAP_TYPE = new TypeToken<Map<String, Set<UUID>>>() {}.getType();

    private static volatile List<Zone> zones = List.of();
    /** Schneller Zugriff beim Bauen: Dimension → Spieler-UUID → Rechtecke dieses Spielers. */
    private static volatile Map<String, Map<UUID, List<Box>>> lookup = Map.of();

    private BuildZones() {
    }

    /** Achsenparalleles Block-Rechteck in X/Z-Koordinaten, beide Ecken eingeschlossen. */
    public record Box(int minX, int minZ, int maxX, int maxZ) {

        public static Box of(int x1, int z1, int x2, int z2) {
            return new Box(Math.min(x1, x2), Math.min(z1, z2), Math.max(x1, x2), Math.max(z1, z2));
        }

        public boolean contains(int x, int z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }

        public boolean intersects(Box other) {
            return maxX >= other.minX && minX <= other.maxX && maxZ >= other.minZ && minZ <= other.maxZ;
        }

        public long blockCount() {
            return (long) (maxX - minX + 1) * (maxZ - minZ + 1);
        }

        /** Schneidet {@code cut} aus diesem Rechteck heraus und liefert bis zu 4 disjunkte Rest-Rechtecke. */
        public List<Box> subtract(Box cut) {
            if (!intersects(cut)) return List.of(this);

            List<Box> rest = new ArrayList<>(4);
            if (minX < cut.minX) {
                rest.add(new Box(minX, minZ, cut.minX - 1, maxZ));
            }
            if (maxX > cut.maxX) {
                rest.add(new Box(cut.maxX + 1, minZ, maxX, maxZ));
            }
            int innerMinX = Math.max(minX, cut.minX);
            int innerMaxX = Math.min(maxX, cut.maxX);
            if (minZ < cut.minZ) {
                rest.add(new Box(innerMinX, minZ, innerMaxX, cut.minZ - 1));
            }
            if (maxZ > cut.maxZ) {
                rest.add(new Box(innerMinX, cut.maxZ + 1, innerMaxX, maxZ));
            }
            return rest;
        }
    }

    /** Eine logische Bauzone mit Namen, Dimension, berechtigten Spielern und beliebig vielen Rechtecken. */
    public record Zone(String id, String name, String dimension, List<UUID> players, List<Box> boxes) {

        public Zone normalized() {
            String safeId = (id == null || id.isBlank()) ? UUID.randomUUID().toString() : id.trim();
            String safeName = (name == null || name.isBlank()) ? "Bauzone" : name.trim();
            String safeDim = (dimension == null || dimension.isBlank()) ? "minecraft:overworld" : dimension.trim();
            List<UUID> safePlayers = players == null ? List.of() : List.copyOf(new LinkedHashSet<>(players));
            List<Box> safeBoxes = boxes == null ? List.of() : normalizeBoxes(boxes);
            return new Zone(safeId, safeName, safeDim, safePlayers, safeBoxes);
        }

        public long totalBlocks() {
            long sum = 0;
            for (Box box : boxes) sum += box.blockCount();
            return sum;
        }
    }

    public static void load() {
        load(FILE);
    }

    static synchronized void load(Path file) {
        try {
            if (!Files.exists(file)) {
                zones = List.of();
                lookup = Map.of();
                return;
            }

            String content = Files.readString(file, StandardCharsets.UTF_8);
            if (content.isBlank()) {
                zones = List.of();
                lookup = Map.of();
                return;
            }

            JsonElement root = JsonParser.parseString(content);
            if (root.isJsonArray()) {
                List<Zone> loaded = GSON.fromJson(root, ZONE_LIST_TYPE);
                List<Zone> normalized = loaded == null ? List.of()
                        : loaded.stream().map(Zone::normalized).filter(z -> !z.boxes().isEmpty()).toList();
                setZones(normalized);
                return;
            }

            if (root.isJsonObject()) {
                // Altes Chunk-Format ("dimension;chunkX;chunkZ" → UUIDs) automatisch in benannte Zonen überführen
                Map<String, Set<UUID>> legacy = GSON.fromJson(root, LEGACY_MAP_TYPE);
                List<Zone> migrated = migrateLegacyChunks(legacy);
                Path backup = file.resolveSibling("buildzones.legacy.json");
                if (!Files.exists(backup)) {
                    Files.writeString(backup, content, StandardCharsets.UTF_8);
                }
                setZones(migrated);
                save(file);
                return;
            }

            throw new JsonParseException("Erwartet JSON-Array oder Legacy-Objekt");
        } catch (IOException | JsonParseException e) {
            throw new IllegalStateException("[CoreMod] " + file + " konnte nicht geladen werden", e);
        }
    }

    public static boolean allows(ResourceKey<Level> dimension, BlockPos pos, UUID player) {
        return allows(dimension, pos.getX(), pos.getZ(), player);
    }

    public static boolean allows(ResourceKey<Level> dimension, int x, int z, UUID player) {
        Map<UUID, List<Box>> byPlayer = lookup.get(dimension.location().toString());
        if (byPlayer == null) return false;
        List<Box> playerBoxes = byPlayer.get(player);
        if (playerBoxes == null) return false;

        for (int i = 0; i < playerBoxes.size(); i++) {
            if (playerBoxes.get(i).contains(x, z)) return true;
        }
        return false;
    }

    public static List<Zone> all() {
        return zones;
    }

    public static synchronized Zone create(String name, String dimension, Collection<UUID> players, Collection<Box> initialBoxes) throws IOException {
        return create(FILE, name, dimension, players, initialBoxes);
    }

    static synchronized Zone create(Path file, String name, String dimension, Collection<UUID> players, Collection<Box> initialBoxes) throws IOException {
        List<Box> boxes = normalizeBoxes(initialBoxes);
        if (boxes.isEmpty()) throw new IllegalArgumentException("Mindestens ein Bereich erforderlich");

        String safeName = (name == null || name.isBlank()) ? "Bauzone " + (zones.size() + 1) : name.trim();
        Zone created = new Zone(UUID.randomUUID().toString(), safeName, dimension, players == null ? List.of() : List.copyOf(players), boxes).normalized();

        List<Zone> updated = new ArrayList<>(zones);
        updated.add(created);
        setZones(updated);
        save(file);
        return created;
    }

    public static synchronized Zone rename(String id, String newName) throws IOException {
        return rename(FILE, id, newName);
    }

    static synchronized Zone rename(Path file, String id, String newName) throws IOException {
        if (newName == null || newName.isBlank()) throw new IllegalArgumentException("Zonen-Name darf nicht leer sein");
        return replaceZone(file, id, z -> new Zone(z.id(), newName.trim(), z.dimension(), z.players(), z.boxes()));
    }

    public static synchronized Zone addBoxes(String id, Collection<Box> additions) throws IOException {
        return addBoxes(FILE, id, additions);
    }

    static synchronized Zone addBoxes(Path file, String id, Collection<Box> additions) throws IOException {
        if (additions == null || additions.isEmpty()) throw new IllegalArgumentException("Keine Bereiche angegeben");
        return replaceZone(file, id, z -> {
            List<Box> merged = new ArrayList<>(z.boxes());
            for (Box add : additions) {
                merged = addBox(merged, add);
            }
            return new Zone(z.id(), z.name(), z.dimension(), z.players(), merged);
        });
    }

    /** Schneidet Rechtecke aus einer Zone heraus. Bleibt kein Bereich übrig, wird die Zone gelöscht und {@code null} geliefert. */
    @Nullable
    public static synchronized Zone cutBoxes(String id, Collection<Box> cuts) throws IOException {
        return cutBoxes(FILE, id, cuts);
    }

    @Nullable
    static synchronized Zone cutBoxes(Path file, String id, Collection<Box> cuts) throws IOException {
        if (cuts == null || cuts.isEmpty()) throw new IllegalArgumentException("Keine Bereiche angegeben");

        List<Zone> updated = new ArrayList<>(zones.size());
        Zone result = null;
        boolean found = false;

        for (Zone zone : zones) {
            if (!zone.id().equals(id)) {
                updated.add(zone);
                continue;
            }
            found = true;
            List<Box> remaining = new ArrayList<>(zone.boxes());
            for (Box cut : cuts) {
                remaining = subtractBox(remaining, cut);
            }
            if (!remaining.isEmpty()) {
                result = new Zone(zone.id(), zone.name(), zone.dimension(), zone.players(), remaining);
                updated.add(result);
            }
        }
        if (!found) throw new NoSuchElementException("Bauzone nicht gefunden: " + id);

        setZones(updated);
        save(file);
        return result;
    }

    public static synchronized Zone addPlayers(String id, Collection<UUID> players) throws IOException {
        return addPlayers(FILE, id, players);
    }

    static synchronized Zone addPlayers(Path file, String id, Collection<UUID> players) throws IOException {
        if (players == null || players.isEmpty()) throw new IllegalArgumentException("Keine Spieler angegeben");
        return replaceZone(file, id, z -> {
            Set<UUID> merged = new LinkedHashSet<>(z.players());
            merged.addAll(players);
            return new Zone(z.id(), z.name(), z.dimension(), List.copyOf(merged), z.boxes());
        });
    }

    public static synchronized Zone removePlayers(String id, Collection<UUID> players) throws IOException {
        return removePlayers(FILE, id, players);
    }

    static synchronized Zone removePlayers(Path file, String id, Collection<UUID> players) throws IOException {
        if (players == null || players.isEmpty()) throw new IllegalArgumentException("Keine Spieler angegeben");
        return replaceZone(file, id, z -> {
            Set<UUID> remaining = new LinkedHashSet<>(z.players());
            remaining.removeAll(players);
            return new Zone(z.id(), z.name(), z.dimension(), List.copyOf(remaining), z.boxes());
        });
    }

    public static synchronized Zone update(String id, @Nullable String name, @Nullable List<UUID> players, @Nullable List<Box> newBoxes) throws IOException {
        return update(FILE, id, name, players, newBoxes);
    }

    static synchronized Zone update(Path file, String id, @Nullable String name, @Nullable List<UUID> players, @Nullable List<Box> newBoxes) throws IOException {
        return replaceZone(file, id, z -> {
            String nextName = name != null && !name.isBlank() ? name.trim() : z.name();
            List<UUID> nextPlayers = players != null ? List.copyOf(new LinkedHashSet<>(players)) : z.players();
            List<Box> nextBoxes = newBoxes != null ? normalizeBoxes(newBoxes) : z.boxes();
            if (nextBoxes.isEmpty()) throw new IllegalArgumentException("Mindestens ein Bereich erforderlich");
            return new Zone(z.id(), nextName, z.dimension(), nextPlayers, nextBoxes);
        });
    }

    public static synchronized void delete(String id) throws IOException {
        delete(FILE, id);
    }

    static synchronized void delete(Path file, String id) throws IOException {
        List<Zone> updated = new ArrayList<>(zones.size());
        boolean found = false;
        for (Zone zone : zones) {
            if (zone.id().equals(id)) {
                found = true;
            } else {
                updated.add(zone);
            }
        }
        if (!found) throw new NoSuchElementException("Bauzone nicht gefunden: " + id);

        setZones(updated);
        save(file);
    }

    /** Alle Bauzonen als JSON-Array, für GET /buildzone. */
    public static String json() {
        return GSON.toJson(zones, ZONE_LIST_TYPE);
    }

    /** Fügt ein Rechteck disjunkt in eine Rechteck-Liste ein und verschmilzt nahtlos angrenzende Streifen. */
    static List<Box> addBox(List<Box> existing, Box addition) {
        Box norm = Box.of(addition.minX(), addition.minZ(), addition.maxX(), addition.maxZ());
        List<Box> next = subtractBox(existing, norm);
        next.add(norm);
        return mergeAdjacent(next);
    }

    static List<Box> subtractBox(List<Box> existing, Box cut) {
        Box norm = Box.of(cut.minX(), cut.minZ(), cut.maxX(), cut.maxZ());
        List<Box> next = new ArrayList<>(existing.size());
        for (Box box : existing) {
            next.addAll(box.subtract(norm));
        }
        return mergeAdjacent(next);
    }

    static List<Box> normalizeBoxes(Collection<Box> input) {
        List<Box> result = new ArrayList<>();
        for (Box box : input) {
            result = addBox(result, box);
        }
        return List.copyOf(result);
    }

    private static List<Box> mergeAdjacent(List<Box> boxes) {
        List<Box> list = new ArrayList<>(boxes);
        boolean changed = true;
        while (changed) {
            changed = false;
            outer:
            for (int i = 0; i < list.size(); i++) {
                Box a = list.get(i);
                for (int j = i + 1; j < list.size(); j++) {
                    Box b = list.get(j);
                    Box merged = tryMergeAdjacent(a, b);
                    if (merged != null) {
                        list.set(i, merged);
                        list.remove(j);
                        changed = true;
                        break outer;
                    }
                }
            }
        }
        return list;
    }

    @Nullable
    private static Box tryMergeAdjacent(Box a, Box b) {
        if (a.minX() == b.minX() && a.maxX() == b.maxX()) {
            if (a.maxZ() + 1 == b.minZ()) return new Box(a.minX(), a.minZ(), a.maxX(), b.maxZ());
            if (b.maxZ() + 1 == a.minZ()) return new Box(a.minX(), b.minZ(), a.maxX(), a.maxZ());
        }
        if (a.minZ() == b.minZ() && a.maxZ() == b.maxZ()) {
            if (a.maxX() + 1 == b.minX()) return new Box(a.minX(), a.minZ(), b.maxX(), a.maxZ());
            if (b.maxX() + 1 == a.minX()) return new Box(b.minX(), a.minZ(), a.maxX(), a.maxZ());
        }
        return null;
    }

    @FunctionalInterface
    private interface ZoneMutator {
        Zone mutate(Zone current);
    }

    private static Zone replaceZone(Path file, String id, ZoneMutator mutator) throws IOException {
        List<Zone> updated = new ArrayList<>(zones.size());
        Zone result = null;
        for (Zone zone : zones) {
            if (zone.id().equals(id)) {
                result = mutator.mutate(zone).normalized();
                updated.add(result);
            } else {
                updated.add(zone);
            }
        }
        if (result == null) throw new NoSuchElementException("Bauzone nicht gefunden: " + id);

        setZones(updated);
        save(file);
        return result;
    }

    private static void setZones(List<Zone> nextZones) {
        List<Zone> copy = List.copyOf(nextZones);
        Map<String, Map<UUID, List<Box>>> nextLookup = new HashMap<>();

        for (Zone zone : copy) {
            if (zone.boxes().isEmpty() || zone.players().isEmpty()) continue;
            Map<UUID, List<Box>> byPlayer = nextLookup.computeIfAbsent(zone.dimension(), k -> new HashMap<>());
            for (UUID player : zone.players()) {
                byPlayer.computeIfAbsent(player, k -> new ArrayList<>()).addAll(zone.boxes());
            }
        }

        zones = copy;
        lookup = nextLookup;
    }

    private static void save(Path file) throws IOException {
        Path parent = file.getParent();
        if (parent != null) Files.createDirectories(parent);
        Files.writeString(file, GSON.toJson(zones, ZONE_LIST_TYPE), StandardCharsets.UTF_8);
    }

    private static List<Zone> migrateLegacyChunks(@Nullable Map<String, Set<UUID>> legacy) {
        if (legacy == null || legacy.isEmpty()) return List.of();

        record GroupKey(String dimension, List<UUID> players) {
        }
        Map<GroupKey, Map<Integer, TreeSet<Integer>>> grouped = new LinkedHashMap<>();

        for (Map.Entry<String, Set<UUID>> entry : legacy.entrySet()) {
            String[] parts = entry.getKey().split(";");
            if (parts.length != 3) continue;
            int cx;
            int cz;
            try {
                cx = Integer.parseInt(parts[1]);
                cz = Integer.parseInt(parts[2]);
            } catch (NumberFormatException e) {
                continue;
            }
            List<UUID> sortedPlayers = entry.getValue() == null ? List.of()
                    : entry.getValue().stream().sorted(Comparator.comparing(UUID::toString)).toList();
            if (sortedPlayers.isEmpty()) continue;

            GroupKey key = new GroupKey(parts[0], sortedPlayers);
            grouped.computeIfAbsent(key, k -> new HashMap<>())
                    .computeIfAbsent(cz, k -> new TreeSet<>())
                    .add(cx);
        }

        List<Zone> result = new ArrayList<>();
        int idx = 0;
        for (Map.Entry<GroupKey, Map<Integer, TreeSet<Integer>>> entry : grouped.entrySet()) {
            idx++;
            List<Box> chunkBoxes = mergeChunkRows(entry.getValue());
            List<Box> blockBoxes = chunkBoxes.stream()
                    .map(b -> new Box(b.minX() * 16, b.minZ() * 16, b.maxX() * 16 + 15, b.maxZ() * 16 + 15))
                    .toList();
            result.add(new Zone(UUID.randomUUID().toString(), "Bauzone " + idx, entry.getKey().dimension(),
                    entry.getKey().players(), mergeAdjacent(blockBoxes)));
        }
        return result;
    }

    private static List<Box> mergeChunkRows(Map<Integer, TreeSet<Integer>> zMap) {
        List<Integer> zRows = zMap.keySet().stream().sorted().toList();
        Map<String, Box> active = new HashMap<>();
        List<Box> finished = new ArrayList<>();

        for (int z : zRows) {
            TreeSet<Integer> xs = zMap.get(z);
            Map<String, Box> nextActive = new HashMap<>();

            Integer startX = null;
            int prevX = 0;
            for (int x : xs) {
                if (startX == null) {
                    startX = x;
                    prevX = x;
                } else if (x == prevX + 1) {
                    prevX = x;
                } else {
                    attachChunkInterval(active, nextActive, finished, startX, prevX, z);
                    startX = x;
                    prevX = x;
                }
            }
            if (startX != null) {
                attachChunkInterval(active, nextActive, finished, startX, prevX, z);
            }
            active = nextActive;
        }
        return finished;
    }

    private static void attachChunkInterval(Map<String, Box> active, Map<String, Box> nextActive,
                                            List<Box> finished, int minX, int maxX, int z) {
        String key = minX + "_" + maxX;
        Box existing = active.get(key);
        if (existing != null && existing.maxZ() + 1 == z) {
            Box extended = new Box(existing.minX(), existing.minZ(), existing.maxX(), z);
            int idx = finished.indexOf(existing);
            if (idx >= 0) finished.set(idx, extended);
            nextActive.put(key, extended);
        } else {
            Box created = new Box(minX, z, maxX, z);
            nextActive.put(key, created);
            finished.add(created);
        }
    }
}
