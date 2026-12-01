package de.niconagel.coremod.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.override.levelHandling.IDhApiSaveStructure;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiChunkModifiedEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import com.seibel.distanthorizons.core.api.internal.SharedApi;
import com.seibel.distanthorizons.core.level.ClientLevelModule;
import com.seibel.distanthorizons.core.level.DhClientLevel;
import com.seibel.distanthorizons.core.level.IDhClientLevel;
import com.seibel.distanthorizons.core.world.IDhClientWorld;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.ILevelWrapper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Distant Horizons für alle (nur auf unserem Server). Die LODs aller Spieler werden auf trainOS kombiniert:
 * <ol>
 *     <li><b>Vor dem Betreten</b> ({@link #prepare}, auf dem Startbildschirm, DH hat die Datenbank noch nicht offen):
 *     alles hochladen, was DH hier seit dem letzten Abgleich gebaut hat (beim ersten Mal den ganzen bisherigen Cache,
 *     auch aus dem alten Ordner), dann alles, was trainOS kombiniert hat, direkt in die DH-Datenbank schreiben. Eigene,
 *     noch nicht kombinierte Abschnitte bleiben dabei unangetastet. Ohne jeden Cache: Startpaket (eine Datei).</li>
 *     <li><b>Im Spiel</b> (alle 10 s): neu gebaute Abschnitte direkt aus DHs Datenbankdatei lesen und hochladen,
 *     Änderungen anderer direkt in die Datei schreiben und DH nur sagen, welche Abschnitte es neu zeichnen soll.
 *     DHs Arbeits-Threads sind dafür nie beteiligt. Abschnitte in Sichtweite echter Chunks baut DH selbst; die bleiben
 *     unangetastet. Größere Rückstände bleiben für das nächste Betreten.</li>
 * </ol>
 * Die gröberen Stufen (weite Sicht) rechnet trainOS; DH muss sie nicht nachrechnen.
 * Nutzt DH-Interna (DhClientLevel-Neuzeichnen, dh_sqlite) und ist damit an DH 3.3 gebunden
 * (Version in neoforge.mods.toml). Wird nur geladen, wenn DH installiert ist.
 */
final class DhSync {

    /** Ordner der LOD-Datenbanken auf unserem Server, muss zu mods_dh.CLIENT_FOLDER in trainOS passen. */
    static final String FOLDER = "Distant_Horizons_server_data/TFBW";
    /** Wo DH vor der CoreMod-Ordnerwahl gespeichert hat: Servername vom Startbildschirm, wie DH ihn maskiert. */
    private static final String LEGACY_FOLDER = "Distant_Horizons_server_data/TFs+in+der+Blockwelt";
    private static final String DB_NAME = "DistantHorizons.sqlite";

    private static final Logger LOGGER = LoggerFactory.getLogger(DhSync.class);
    private static final long UPLOAD_EVERY_MS = 10_000;
    private static final long CHANGES_EVERY_MS = 10_000;
    private static final long INFO_EVERY_MS = 10 * 60_000;
    private static final long AUTH_RETRY_MS = 10 * 60_000;
    private static final int UPLOAD_BATCH = 128;
    private static final int UPLOAD_BYTES = 6 * 1024 * 1024;
    private static final int PREPARE_PAGE = 2000;
    private static final int LIVE_PAGE = 500;
    private static final String COLUMNS = "DetailLevel, PosX, PosZ, DataChecksum, Data, NorthAdjData, SouthAdjData, EastAdjData, "
            + "WestAdjData, ColumnGenerationStep, ColumnWorldCompressionMode, Mapping, DataFormatVersion, CompressionMode, "
            + "LastModifiedUnixDateTime, CreatedUnixDateTime";
    private static final SecureRandom RANDOM = new SecureRandom();

    private static volatile JsonObject info;
    private static String token;
    private static long tokenUntil, authRetryAt, nextUpload, nextChanges, nextInfo, backoffUntil;

    private DhSync() {
    }

    static void init() {
        try {
            DhApi.overrides.bind(IDhApiSaveStructure.class, new Ordner());
            DhApi.events.bind(DhApiChunkModifiedEvent.class, new Geaendert());
        } catch (RuntimeException | LinkageError e) {
            LOGGER.warn("[CoreMod] Distant Horizons passt nicht (andere Version?), LOD-Sync aus", e);
            return;
        }
        Thread thread = new Thread(DhSync::loop, "CoreMod-DhSync");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    static boolean onOurServer() {
        Minecraft minecraft = Minecraft.getInstance();
        ServerData server = minecraft == null ? null : minecraft.getCurrentServer();
        return server != null && Startbildschirm.SERVER.equalsIgnoreCase(server.ip);
    }

    private static Path database(Path gameDir, String dimension) {
        if (dimension == null || dimension.isBlank() || dimension.contains("..") || dimension.contains("/") || dimension.contains("\\")) {
            throw new IllegalArgumentException("Ungültige Dimension: " + dimension);
        }
        Path base = gameDir.toAbsolutePath().normalize().resolve(FOLDER);
        Path db = base.resolve(dimension.replace(":", "@@")).resolve(DB_NAME).normalize();
        if (!db.startsWith(base)) throw new IllegalArgumentException("Ungültiger Datenbankpfad: " + dimension);
        return db;
    }

    /** Fester Ordner je Dimension, unabhängig davon, wie der Spieler den Server nennt. */
    private static final class Ordner implements IDhApiSaveStructure {
        @Override
        public File overrideFilePath(File current, IDhApiLevelWrapper level) {
            if (!onOurServer()) return null;
            return database(FMLPaths.GAMEDIR.get(), level.getDimensionName()).getParent().toFile();
        }
    }

    /** DH hat aus einem geladenen Chunk LODs gebaut oder geändert: den Abschnitt zum Hochladen vormerken. */
    private static final class Geaendert extends DhApiChunkModifiedEvent {
        @Override
        public void onChunkModified(DhApiEventParam<EventParam> event) {
            if (!onOurServer()) return;
            EventParam p = event.value;
            DhStand.get().markDirty(p.levelWrapper.getDimensionName(), Math.floorDiv(p.chunkX, 4), Math.floorDiv(p.chunkZ, 4));
        }
    }

    /** DHs eigener SQLite-Treiber (dh_sqlite, umbenanntes sqlite-jdbc). */
    private static Connection connect(Path db) throws SQLException {
        Properties properties = new Properties();
        properties.setProperty("busy_timeout", "30000");
        return new dh_sqlite.JDBC().connect("jdbc:dh_sqlite:" + db.toAbsolutePath(), properties);
    }

    private static void phase(String text, long total) {
        ContentSync.dhPhase = text;
        ContentSync.dhTotal = total;
        ContentSync.dhDone.set(0);
    }

    // ------------------------------------------------------------------ vor dem Betreten

    /** Auf dem Startbildschirm (Thread von ContentSync), bevor DH die Datenbanken öffnet. */
    static void prepare(Path gameDir, JsonObject dhInfo) throws Exception {
        info = dhInfo;
        if (!dhInfo.get("enabled").getAsBoolean()) return;
        DhStand stand = DhStand.get();
        for (JsonElement element : dhInfo.getAsJsonArray("dimensions")) {
            JsonObject dim = element.getAsJsonObject();
            String dimension = dim.get("dimension").getAsString();
            Path db = database(gameDir, dimension);
            DhStand.Dim local = stand.dim(dimension);
            if (!Files.isRegularFile(db)) migrateLegacy(gameDir, dimension, db, stand);

            // 1. Eigene Arbeit hochladen (auch vor einem erzwungenen Startpaket - sie geht so nicht verloren)
            Set<Long> own = Files.isRegularFile(db) ? uploadLocal(db, dimension, local) : Set.of();

            // 2. Kein Cache (oder erzwungen): Startpaket als Grundlage
            int snapshot = dim.get("snapshot").isJsonNull() ? 0 : dim.get("snapshot").getAsInt();
            if (DhStand.needsSnapshot(Files.isRegularFile(db), local, snapshot, dhInfo.get("force_after").getAsInt())) {
                installSnapshot(gameDir, db, dim, stand);
                own = Set.of();
            }

            // 3. Was trainOS kombiniert hat, in die eigene Datenbank schreiben
            if (Files.isRegularFile(db)) downloadChanges(db, dimension, local, own, stand);
        }
    }

    /** Erster Start mit fester Ordnerwahl: den bisherigen Cache dieses Servers übernehmen (kopieren, das Original bleibt). */
    private static void migrateLegacy(Path gameDir, String dimension, Path db, DhStand stand) throws IOException {
        Path legacy = gameDir.resolve(LEGACY_FOLDER);
        if (!Files.isDirectory(legacy)) return;
        String suffix = dimension.replace(":", "@@");
        Path best = null;
        try (Stream<Path> dirs = Files.list(legacy)) {
            for (Path dir : dirs.toList()) {
                String name = dir.getFileName().toString();
                Path candidate = dir.resolve(DB_NAME);
                if ((name.equals(suffix) || name.endsWith("@" + suffix)) && Files.isRegularFile(candidate)
                        && (best == null || Files.size(candidate) > Files.size(best))) best = candidate;
            }
        }
        if (best == null) return;
        phase("Distant Horizons: bisherigen Cache übernehmen", 0);
        Files.createDirectories(db.getParent());
        for (String ext : new String[]{"", "-wal"}) {
            Path from = best.resolveSibling(DB_NAME + ext);
            if (Files.isRegularFile(from)) Files.copy(from, db.resolveSibling(DB_NAME + ext), StandardCopyOption.REPLACE_EXISTING);
        }
        stand.installed(dimension, 0, 0);
        LOGGER.info("[CoreMod] Distant-Horizons-Cache aus {} übernommen", best);
    }

    /**
     * Lädt alle Abschnitte der Stufe 0 hoch, die DH seit dem letzten Abgleich geschrieben hat. Gibt ihre Positionen
     * zurück: die werden beim Zurückschreiben nicht überschrieben (trainOS mischt sie noch und schickt sie dann neu).
     */
    private static Set<Long> uploadLocal(Path db, String dimension, DhStand.Dim local) throws Exception {
        long start = System.currentTimeMillis();
        Set<Long> own = new HashSet<>();
        boolean allSent = true;
        try (Connection connection = connect(db)) {
            long count;
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT count(*) FROM FullData WHERE DetailLevel=0 AND LastModifiedUnixDateTime > ?")) {
                statement.setLong(1, local.watermark);
                try (ResultSet rs = statement.executeQuery()) {
                    count = rs.next() ? rs.getLong(1) : 0;
                }
            }
            if (count == 0) {
                DhStand.get().uploaded(dimension, start);
                return own;
            }
            phase("Distant Horizons: eigene LODs hochladen", count);
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT " + COLUMNS + " FROM FullData WHERE DetailLevel=0 AND LastModifiedUnixDateTime > ?")) {
                statement.setLong(1, local.watermark);
                try (ResultSet rs = statement.executeQuery()) {
                    List<byte[]> batch = new ArrayList<>();
                    int bytes = 0;
                    while (rs.next()) {
                        DhStand.Row row = row(rs);
                        own.add(DhStand.pack(row.x(), row.z()));
                        if (!allSent) continue;          // nur noch merken, was geschützt bleiben muss
                        byte[] dto = row.toDto();
                        batch.add(dto);
                        bytes += dto.length;
                        if (batch.size() >= UPLOAD_BATCH || bytes >= UPLOAD_BYTES) {
                            allSent = send(dimension, batch, true);
                            ContentSync.dhDone.addAndGet(batch.size());
                            batch.clear();
                            bytes = 0;
                        }
                    }
                    if (allSent && !batch.isEmpty()) allSent = send(dimension, batch, true);
                }
            }
        }
        if (allSent) DhStand.get().uploaded(dimension, start);
        else LOGGER.info("[CoreMod] Eigene LODs nicht (ganz) hochgeladen, nächster Versuch beim nächsten Start");
        return own;
    }

    private static DhStand.Row row(ResultSet rs) throws SQLException {
        byte[][] blobs = new byte[DhStand.Row.BLOBS.length][];
        for (int i = 0; i < blobs.length; i++) blobs[i] = rs.getBytes(DhStand.Row.BLOBS[i]);
        return new DhStand.Row(rs.getInt("DetailLevel"), rs.getInt("PosX"), rs.getInt("PosZ"), rs.getInt("DataChecksum"), blobs,
                rs.getByte("DataFormatVersion"), rs.getByte("CompressionMode"), rs.getLong("LastModifiedUnixDateTime"),
                rs.getLong("CreatedUnixDateTime"));
    }

    private static void installSnapshot(Path gameDir, Path db, JsonObject dim, DhStand stand) throws Exception {
        long size = dim.get("size").getAsLong();
        phase("Distant Horizons: Startpaket laden (" + size / (1024 * 1024) + " MiB)", size);
        Path tmp = ContentSync.download(gameDir, dim.get("url").getAsString(), dim.get("sha256").getAsString(), ContentSync.dhDone);
        try {
            ContentSync.validateSqlite(tmp);
            Files.createDirectories(db.getParent());
            for (String ext : new String[]{"-wal", "-shm"}) Files.deleteIfExists(db.resolveSibling(DB_NAME + ext));
            Files.move(tmp, db, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
        String dimension = dim.get("dimension").getAsString();
        stand.installed(dimension, dim.get("snapshot").getAsInt(), dim.get("seq").getAsLong());
        stand.uploaded(dimension, System.currentTimeMillis());
        LOGGER.info("[CoreMod] Distant-Horizons-Startpaket #{} für {} installiert", dim.get("snapshot"), dimension);
    }

    /** Alle Änderungen seit dem eigenen Stand in die DH-Datenbank schreiben (alle Stufen, eigene Stufe-0-Abschnitte ausgenommen). */
    private static void downloadChanges(Path db, String dimension, DhStand.Dim local, Set<Long> own, DhStand stand) throws Exception {
        if (local.seq < 0) return;
        // Geschriebene Zeilen bekommen einen Zeitstempel vor dem Abgleich: sie zählen nie als eigene Arbeit
        long stamp = local.watermark - 1;
        boolean first = true;
        try (Connection connection = connect(db)) {
            connection.setAutoCommit(false);
            try (PreparedStatement insert = connection.prepareStatement(INSERT)) {
                while (true) {
                    Changes changes = fetchChanges(dimension, local.seq, PREPARE_PAGE);
                    if (first) {
                        if (changes.latest <= local.seq) return;
                        phase("Distant Horizons: LODs der anderen übernehmen", changes.latest - local.seq);
                        first = false;
                    }
                    for (byte[] dto : changes.sections) {
                        DhStand.Row row = DhStand.Row.fromDto(dto);
                        if (row.level() == 0 && own.contains(DhStand.pack(row.x(), row.z()))) continue;
                        bind(insert, row, stamp);
                        insert.addBatch();
                    }
                    insert.executeBatch();
                    connection.commit();
                    ContentSync.dhDone.addAndGet(changes.next - local.seq);
                    stand.setSeq(dimension, changes.next);
                    stand.save();
                    if (changes.sections.isEmpty() || changes.next >= changes.latest) break;
                }
            }
        }
    }

    private record Changes(List<byte[]> sections, long next, long latest) {
    }

    /** Zeile wie DH sie speichert; ApplyToParent = 0, die gröberen Stufen kommen fertig von trainOS. */
    private static final String INSERT = "INSERT OR REPLACE INTO FullData (MinY, " + COLUMNS
            + ", ApplyToParent, ApplyToChildren, Regenerate) VALUES (0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 0, 0)";

    /** {@code stamp}: Zeitstempel vor dem eigenen Upload-Stand, damit die Zeile nie als eigene Arbeit zählt. */
    private static void bind(PreparedStatement insert, DhStand.Row row, long stamp) throws SQLException {
        int i = 1;
        insert.setInt(i++, row.level());
        insert.setInt(i++, row.x());
        insert.setInt(i++, row.z());
        insert.setInt(i++, row.checksum());
        for (byte[] blob : row.blobs()) insert.setBytes(i++, blob);
        insert.setByte(i++, row.format());
        insert.setByte(i++, row.compression());
        insert.setLong(i++, stamp);
        insert.setLong(i, row.created());
    }

    private static Changes fetchChanges(String dimension, long since, int limit) throws IOException, InterruptedException {
        URI uri = ContentSync.verifiedUrl(info.get("changes_url").getAsString() + "?dimension=" + URLEncoder.encode(dimension, StandardCharsets.UTF_8)
                + "&since=" + since + "&limit=" + limit);
        HttpResponse<byte[]> response = ContentSync.HTTP.send(HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(2)).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());
        return new Changes(DhStand.readBatch(response.body()),
                Long.parseLong(response.headers().firstValue("X-DH-Next").orElseThrow()),
                Long.parseLong(response.headers().firstValue("X-DH-Latest").orElseThrow()));
    }

    // ------------------------------------------------------------------ Hochladen (gemeinsam)

    /** Schickt ein TFDH-Paket. {@code wait}: bei voller Warteschlange auf trainOS warten statt aufgeben (vor dem Betreten). */
    private static boolean send(String dimension, List<byte[]> sections, boolean wait) throws InterruptedException {
        for (int attempt = 0; attempt < 30; attempt++) {
            String auth = token();
            if (auth == null) return false;
            try {
                URI uri = ContentSync.verifiedUrl(info.get("upload_url").getAsString() + "?dimension=" + URLEncoder.encode(dimension, StandardCharsets.UTF_8));
                HttpResponse<String> response = ContentSync.HTTP.send(HttpRequest.newBuilder(uri)
                        .timeout(Duration.ofSeconds(120))
                        .header("Authorization", "Bearer " + auth)
                        .header("Content-Type", "application/octet-stream")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(DhStand.writeBatch(sections))).build(), HttpResponse.BodyHandlers.ofString());
                switch (response.statusCode()) {
                    case 200 -> {
                        return true;
                    }
                    case 401 -> token = null;
                    case 400 -> {
                        LOGGER.warn("[CoreMod] LOD-Upload abgelehnt: {}", response.body());
                        return true;   // trainOS will diese Daten nicht, nicht endlos wiederholen
                    }
                    default -> {
                        if (!wait) return false;   // 429/503: im Spiel später
                    }
                }
            } catch (IOException e) {
                if (!wait) return false;
            }
            Thread.sleep(10_000);
        }
        return false;
    }

    /** Token von trainOS: bei Mojang mit zufälliger serverId anmelden, trainOS prüft das bei Mojang nach. */
    private static synchronized String token() {
        long now = System.currentTimeMillis();
        if (token != null && now < tokenUntil) return token;
        if (now < authRetryAt) return null;
        authRetryAt = now + AUTH_RETRY_MS;
        try {
            Minecraft minecraft = Minecraft.getInstance();
            for (int i = 0; i < 120 && (minecraft == null || minecraft.getMinecraftSessionService() == null); i++) {
                Thread.sleep(1000);                 // beim Spielstart ist Minecraft noch nicht fertig
                minecraft = Minecraft.getInstance();
            }
            byte[] random = new byte[20];
            RANDOM.nextBytes(random);
            String serverId = HexFormat.of().formatHex(random);
            MojangAuth.joinServer(minecraft.getMinecraftSessionService(),
                    minecraft.getUser().getProfileId(), minecraft.getUser().getAccessToken(), serverId, () -> true);
            JsonObject body = new JsonObject();
            body.addProperty("name", minecraft.getUser().getName());
            body.addProperty("server_id", serverId);
            URI authUri = ContentSync.verifiedUrl(info.get("auth_url").getAsString());
            HttpResponse<String> response = ContentSync.HTTP.send(HttpRequest.newBuilder(authUri)
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                LOGGER.info("[CoreMod] LOD-Upload nicht möglich (HTTP {}): {}", response.statusCode(), response.body());
                return null;
            }
            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
            token = json.get("token").getAsString();
            tokenUntil = now + Math.max(60, json.get("expires_in").getAsLong() - 600) * 1000;
            return token;
        } catch (Exception e) {
            LOGGER.info("[CoreMod] LOD-Upload: Anmeldung fehlgeschlagen ({})", e.toString());
            return null;
        }
    }

    // ------------------------------------------------------------------ im Spiel

    private static void loop() {
        while (true) {
            try {
                Thread.sleep(1000);
                long now = System.currentTimeMillis();
                if (!onOurServer() || now < backoffUntil) continue;
                if (info == null || now >= nextInfo) {
                    nextInfo = now + INFO_EVERY_MS;
                    info = fetchInfo();
                }
                if (!info.get("enabled").getAsBoolean()) continue;
                if (now >= nextUpload) {
                    nextUpload = now + UPLOAD_EVERY_MS;
                    uploadDirty();
                }
                if (now >= nextChanges) {
                    nextChanges = now + CHANGES_EVERY_MS;
                    applyChanges();
                }
                DhStand.get().save();
            } catch (InterruptedException e) {
                return;
            } catch (Exception | LinkageError e) {
                LOGGER.warn("[CoreMod] LOD-Sync: {}", e.toString());
                backoffUntil = System.currentTimeMillis() + 60_000;
            }
        }
    }

    private static JsonObject fetchInfo() throws IOException, InterruptedException {
        HttpResponse<String> response = ContentSync.HTTP.send(HttpRequest.newBuilder(URI.create(ContentSync.SITE + "/api/coremod/dh"))
                .timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private static JsonObject dimInfo(String dimension) {
        for (JsonElement element : info.getAsJsonArray("dimensions")) {
            if (element.getAsJsonObject().get("dimension").getAsString().equals(dimension)) return element.getAsJsonObject();
        }
        return null;
    }

    /** Im Spiel gebaute Abschnitte: direkt aus DHs Datenbankdatei lesen (eigene Verbindung, WAL) - DH arbeitet dafür nicht. */
    private static void uploadDirty() throws Exception {
        Path gameDir = FMLPaths.GAMEDIR.get();
        for (String dimension : DhStand.get().dimensionsWithDirty()) {
            Path db = database(gameDir, dimension);
            if (dimInfo(dimension) == null || !Files.isRegularFile(db)) continue;
            List<Long> positions = DhStand.get().takeDirty(dimension, UPLOAD_BATCH);
            boolean done = false;
            try {
                List<byte[]> sections = new ArrayList<>();
                try (Connection connection = connect(db);
                     PreparedStatement statement = connection.prepareStatement(
                             "SELECT " + COLUMNS + " FROM FullData WHERE DetailLevel=0 AND PosX=? AND PosZ=?")) {
                    for (long packed : positions) {
                        statement.setInt(1, DhStand.x(packed));
                        statement.setInt(2, DhStand.z(packed));
                        try (ResultSet rs = statement.executeQuery()) {
                            if (rs.next()) sections.add(row(rs).toDto());
                        }
                    }
                }
                done = sections.isEmpty() || send(dimension, sections, false);
                if (!done) backoffUntil = System.currentTimeMillis() + 60_000;
            } finally {
                if (!done) DhStand.get().giveBack(dimension, positions);
            }
        }
    }

    /** Die geladene DH-Ebene der Dimension, null = nicht geladen. */
    private static IDhClientLevel level(String dimension) {
        IDhClientWorld world = SharedApi.tryGetDhClientWorld();
        if (world == null || DhApi.Delayed.worldProxy == null || !DhApi.Delayed.worldProxy.worldLoaded()) return null;
        for (IDhApiLevelWrapper wrapper : DhApi.Delayed.worldProxy.getAllLoadedLevelWrappers()) {
            if (wrapper instanceof ILevelWrapper core && dimension.equals(wrapper.getDimensionName())) return world.getClientLevel(core);
        }
        return null;
    }

    /**
     * Änderungen anderer: direkt in DHs Datenbankdatei schreiben (eigene Verbindung, ein kurzer Schreibvorgang) und DH
     * nur die Abschnitte zum Neuzeichnen melden. Ausgelassen: Stufe-0-Abschnitte in Sichtweite echter Chunks (dort baut
     * DH aus dem echten Chunk, dessen Ergebnis wir hochladen) und eigene, noch nicht hochgeladene.
     * Ist der Rückstand größer als catchup_limit, holt das nächste Betreten ihn nach.
     */
    private static void applyChanges() throws Exception {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel mcLevel = minecraft.level;
        LocalPlayer player = minecraft.player;
        if (mcLevel == null || player == null) return;
        String dimension = mcLevel.dimension().location().toString();
        IDhClientLevel level = level(dimension);
        Path db = database(FMLPaths.GAMEDIR.get(), dimension);
        if (dimInfo(dimension) == null || level == null || !Files.isRegularFile(db)) return;
        DhStand stand = DhStand.get();
        DhStand.Dim local = stand.dim(dimension);
        if (local.seq < 0) return;

        Changes changes = fetchChanges(dimension, local.seq, LIVE_PAGE);
        if (changes.latest < local.seq) {
            LOGGER.info("[CoreMod] LOD-Master von {} neu angelegt, Startpaket beim nächsten Start", dimension);
            stand.setSeq(dimension, -1);
            return;
        }
        if (changes.sections.isEmpty() || changes.latest - local.seq > info.get("catchup_limit").getAsLong()) return;

        double px = player.getX(), pz = player.getZ();
        double near = minecraft.options.getEffectiveRenderDistance() * 16 + 64;
        List<Long> redraw = new ArrayList<>();
        try (Connection connection = connect(db)) {
            connection.setAutoCommit(false);
            try (PreparedStatement insert = connection.prepareStatement(INSERT)) {
                for (byte[] dto : changes.sections) {
                    DhStand.Row row = DhStand.Row.fromDto(dto);
                    if (row.level() == 0) {
                        double dx = row.x() * 64 + 32 - px, dz = row.z() * 64 + 32 - pz;
                        if (dx * dx + dz * dz < near * near || stand.isDirty(dimension, row.x(), row.z())) continue;
                    }
                    bind(insert, row, local.watermark - 1);
                    insert.addBatch();
                    redraw.add(DhStand.sectionPos(row.level() + 6, row.x(), row.z()));
                }
                insert.executeBatch();
                connection.commit();
            }
        }
        stand.setSeq(dimension, changes.next);
        if (level instanceof DhClientLevel client) {
            ClientLevelModule.ClientRenderState render = client.clientside.ClientRenderStateRef.get();
            if (render != null && render.quadtree != null) redraw.forEach(render.quadtree::queuePosToReload);
        }
        if (changes.next < changes.latest) nextChanges = 0;   // es gibt noch mehr: gleich weiter
    }
}
