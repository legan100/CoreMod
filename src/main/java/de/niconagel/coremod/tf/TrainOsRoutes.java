package de.niconagel.coremod.tf;

import com.blockwelt.modernrailroading.core.math.Vector3;
import com.blockwelt.modernrailroading.platform.neoforge_1_21_1.server.ForgeTrains;
import com.blockwelt.modernrailroading.track.geometry.TrackGeometry;
import com.blockwelt.modernrailroading.track.network.TrackSegment;
import com.blockwelt.modernrailroading.track.routing.TrackView;
import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.mojang.logging.LogUtils;
import de.niconagel.coremod.mainmenu.MainMenu;
import de.niconagel.coremod.tf.Abstellungen.Abstellung;
import de.niconagel.coremod.tf.Abstellungen.Gleis;
import de.niconagel.coremod.tf.Abstellungen.Gleispunkt;
import de.niconagel.coremod.tf.Garnituren.Fahrzeug;
import de.niconagel.coremod.tf.Garnituren.Garnitur;
import de.niconagel.coremod.tf.Gleisnetz.Verbindung;
import de.niconagel.coremod.tf.Strecken.Haltepunkt;
import de.niconagel.coremod.tf.Strecken.Route;
import de.niconagel.coremod.tf.Strecken.Strecke;
import de.niconagel.coremod.utils.PermissionCache;
import net.minecraft.server.MinecraftServer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Synchronisiert Garnituren, Abstellungen und Routen aus trainOS ({@code GET /api/coremod/routes}) in die lokalen JSON-Dateien,
 * indem die gelieferten ModernRailroading-Segment-IDs gegen das geladene Gleisnetz aufgelöst werden.
 */
@EventBusSubscriber(value = Dist.DEDICATED_SERVER)
public final class TrainOsRoutes {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new Gson();
    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private static final String DEFAULT_DIMENSION = "minecraft:overworld";
    private static final int SYNC_INTERVAL_TICKS = 20 * 60 * 5;
    private static final AtomicBoolean SYNCING = new AtomicBoolean(false);

    private TrainOsRoutes() {
    }

    public record Payload(List<ApiRoute> routes, List<ApiGarnitur> garnituren, List<ApiAbstellung> abstellungen) {
    }

    public record ApiRoute(String number, String name, String strecke, String garnitur, String abstellung,
                           String dimension, List<ApiStop> stops) {
    }

    public record ApiStop(String name, String segment, List<String> fallback) {
    }

    public record ApiGarnitur(String id, String name, List<ApiVehicle> vehicles) {
    }

    public record ApiVehicle(String type, boolean reversed) {
    }

    public record ApiAbstellung(String id, String name, List<ApiGleis> gleise) {
    }

    public record ApiGleis(String id, String name, String dimension, List<String> segments) {
    }

    public record SyncResult(int garnituren, int abstellungen, int routes, int skippedGleise, int skippedStops, boolean changed) {
    }

    /** Abstrahiert MR-{@link TrackView} und {@link Gleisnetz#connect}, damit die Import-Logik ohne laufenden Server testbar bleibt. */
    interface TrackLookup {
        SegmentData segment(String dimension, String segmentId);

        ConnectionData connect(String dimension, Gleispunkt a, Gleispunkt b);

        record SegmentData(String segmentId, String startNodeId, String endNodeId, Gleispunkt startPoint,
                           Gleispunkt endPoint, Gleispunkt midPoint, double length) {
        }

        record ConnectionData(Gleispunkt start, Gleispunkt end, double length) {
        }
    }

    record ImportOutcome(List<Garnitur> garnituren, List<Abstellung> abstellungen, List<Strecke> strecken,
                         SyncResult result) {
    }

    private static final TrackLookup LIVE_TRACK_LOOKUP = new TrackLookup() {
        @Override
        public SegmentData segment(String dimension, String segmentId) {
            TrackView view = ForgeTrains.trackView(dimension);
            TrackSegment segment = view.network().findSegment(segmentId);
            if (segment == null) return null;
            TrackGeometry geometry = view.geometry(segmentId);
            if (geometry == null) return null;
            double length = geometry.length();
            return new SegmentData(
                    segmentId,
                    segment.startNodeId(),
                    segment.endNodeId(),
                    point(geometry, segmentId, 0),
                    point(geometry, segmentId, length),
                    point(geometry, segmentId, length * 0.5),
                    length
            );
        }

        @Override
        public ConnectionData connect(String dimension, Gleispunkt a, Gleispunkt b) {
            Verbindung verbindung = Gleisnetz.connect(dimension, a, b);
            return verbindung == null ? null : new ConnectionData(verbindung.start(), verbindung.end(), verbindung.length());
        }

        private static Gleispunkt point(TrackGeometry geometry, String segmentId, double distance) {
            Vector3 position = geometry.sampleAtArcLength(distance).position();
            return new Gleispunkt(segmentId, distance, true, position.x(), position.y(), position.z());
        }
    };

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        sync(event.getServer()).exceptionally(error -> {
            LOGGER.warn("[CoreMod] Initialer trainOS-Routen-Sync fehlgeschlagen: {}", error.getMessage());
            return null;
        });
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (event.getServer().getTickCount() > 0 && event.getServer().getTickCount() % SYNC_INTERVAL_TICKS == 0) {
            sync(event.getServer()).exceptionally(error -> {
                LOGGER.warn("[CoreMod] Periodischer trainOS-Routen-Sync fehlgeschlagen: {}", error.getMessage());
                return null;
            });
        }
    }

    /** Lädt die trainOS-Routen asynchron und wendet die Ergebnisse auf dem Server-Thread an. */
    public static CompletableFuture<SyncResult> sync(MinecraftServer server) {
        if (!SYNCING.compareAndSet(false, true)) {
            return CompletableFuture.failedFuture(new IllegalStateException("trainOS-Routen-Sync läuft bereits."));
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                return fetch();
            } catch (IOException | InterruptedException e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
        }).thenCompose(payload -> server.submit(() -> applyOnServer(server, payload)))
                .whenComplete((result, error) -> SYNCING.set(false));
    }

    private static Payload fetch() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(PermissionCache.apiBaseUrl() + "api/coremod/routes"))
                .timeout(TIMEOUT)
                .header("X-API-Key", PermissionCache.apiKey())
                .GET()
                .build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("trainOS /api/coremod/routes antwortete mit HTTP " + response.statusCode());
        }
        try {
            Payload payload = GSON.fromJson(response.body(), Payload.class);
            if (payload == null) throw new IOException("Leere JSON-Antwort von /api/coremod/routes");
            return payload;
        } catch (JsonParseException e) {
            throw new IOException("Ungültige JSON-Antwort von /api/coremod/routes", e);
        }
    }

    private static SyncResult applyOnServer(MinecraftServer server, Payload payload) {
        ImportOutcome outcome = importData(payload, Garnituren.all(), Abstellungen.all(), Strecken.all(), LIVE_TRACK_LOOKUP);
        if (outcome.result().changed()) {
            try {
                Files.createDirectories(Path.of("CoreMod"));
                if (!outcome.garnituren().equals(Garnituren.all())) Garnituren.save(outcome.garnituren());
                if (!outcome.abstellungen().equals(Abstellungen.all())) Abstellungen.save(outcome.abstellungen());
                if (!outcome.strecken().equals(Strecken.all())) Strecken.save(outcome.strecken());
                MainMenu.refreshMenus(server);
            } catch (IOException e) {
                throw new IllegalStateException("Importierte trainOS-Daten konnten nicht gespeichert werden", e);
            }
        }
        return outcome.result();
    }

    static ImportOutcome importData(Payload payload, List<Garnitur> existingGarnituren,
                                    List<Abstellung> existingAbstellungen, List<Strecke> existingStrecken,
                                    TrackLookup lookup) {
        List<Garnitur> importedGarnituren = parseGarnituren(payload.garnituren());
        List<Garnitur> mergedGarnituren = mergeGarnituren(existingGarnituren, importedGarnituren);

        int[] skippedGleise = {0};
        List<Abstellung> importedAbstellungen = parseAbstellungen(payload.abstellungen(), lookup, skippedGleise);
        List<Abstellung> mergedAbstellungen = mergeAbstellungen(existingAbstellungen, importedAbstellungen);
        Map<String, Abstellung> abstellungById = new HashMap<>();
        for (Abstellung a : mergedAbstellungen) abstellungById.put(a.id(), a);

        int[] skippedStops = {0};
        Map<String, List<Route>> importedByStrecke = parseRoutes(payload.routes(), abstellungById, lookup, skippedStops);
        List<Strecke> mergedStrecken = mergeStrecken(existingStrecken, importedByStrecke);

        boolean changed = !mergedGarnituren.equals(existingGarnituren)
                || !mergedAbstellungen.equals(existingAbstellungen)
                || !mergedStrecken.equals(existingStrecken);
        int routeCount = importedByStrecke.values().stream().mapToInt(List::size).sum();
        SyncResult result = new SyncResult(importedGarnituren.size(), importedAbstellungen.size(), routeCount,
                skippedGleise[0], skippedStops[0], changed);
        return new ImportOutcome(mergedGarnituren, mergedAbstellungen, mergedStrecken, result);
    }

    private static List<Garnitur> parseGarnituren(List<ApiGarnitur> apiGarnituren) {
        if (apiGarnituren == null) return List.of();
        List<Garnitur> list = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        for (ApiGarnitur api : apiGarnituren) {
            if (api == null || isBlank(api.id()) || isBlank(api.name())) continue;
            if (!seenIds.add(api.id())) continue;
            List<Fahrzeug> vehicles = new ArrayList<>();
            if (api.vehicles() != null) {
                for (ApiVehicle v : api.vehicles()) {
                    if (v == null || isBlank(v.type())) continue;
                    vehicles.add(new Fahrzeug(v.type(), v.reversed()));
                }
            }
            list.add(new Garnitur(api.id(), api.name(), List.copyOf(vehicles)));
        }
        return List.copyOf(list);
    }

    private static List<Abstellung> parseAbstellungen(List<ApiAbstellung> apiAbstellungen, TrackLookup lookup, int[] skippedGleise) {
        if (apiAbstellungen == null) return List.of();
        List<Abstellung> list = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        for (ApiAbstellung api : apiAbstellungen) {
            if (api == null || isBlank(api.id()) || isBlank(api.name())) continue;
            if (!seenIds.add(api.id())) continue;
            List<Gleis> gleise = new ArrayList<>();
            if (api.gleise() != null) {
                for (ApiGleis g : api.gleise()) {
                    if (g == null || isBlank(g.id()) || isBlank(g.name())) continue;
                    if (!seenIds.add(g.id())) continue;
                    Gleis resolved = resolveGleis(g, lookup);
                    if (resolved == null) {
                        skippedGleise[0]++;
                        LOGGER.warn("[CoreMod] Gleis '{}' ({}) in Abstellung '{}' konnte keinem gültigen MR-Segment zugeordnet werden.",
                                g.name(), g.id(), api.name());
                    } else {
                        gleise.add(resolved);
                    }
                }
            }
            list.add(new Abstellung(api.id(), api.name(), List.copyOf(gleise)));
        }
        return List.copyOf(list);
    }

    private static Gleis resolveGleis(ApiGleis api, TrackLookup lookup) {
        String dimension = isBlank(api.dimension()) ? DEFAULT_DIMENSION : api.dimension();
        if (api.segments() == null || api.segments().isEmpty()) return null;

        List<TrackLookup.SegmentData> segments = new ArrayList<>();
        for (String segId : api.segments()) {
            if (isBlank(segId)) continue;
            TrackLookup.SegmentData data = lookup.segment(dimension, segId);
            if (data != null) segments.add(data);
        }
        if (segments.isEmpty()) return null;

        if (segments.size() == 1) {
            TrackLookup.SegmentData only = segments.getFirst();
            TrackLookup.ConnectionData conn = lookup.connect(dimension, only.startPoint(), only.endPoint());
            if (conn != null) return new Gleis(api.id(), api.name(), dimension, conn.start(), conn.end(), conn.length());
            return new Gleis(api.id(), api.name(), dimension, only.startPoint(), only.endPoint(), only.length());
        }

        // Äußere Endpunkte der Segmentkette finden (Knoten, die in den Kettensegmenten nur einmal vorkommen)
        Map<String, Integer> nodeDegree = new HashMap<>();
        for (TrackLookup.SegmentData s : segments) {
            if (s.startNodeId() != null) nodeDegree.merge(s.startNodeId(), 1, Integer::sum);
            if (s.endNodeId() != null) nodeDegree.merge(s.endNodeId(), 1, Integer::sum);
        }
        List<Gleispunkt> outerEnds = new ArrayList<>();
        for (TrackLookup.SegmentData s : segments) {
            if (Objects.equals(nodeDegree.get(s.startNodeId()), 1)) outerEnds.add(s.startPoint());
            if (Objects.equals(nodeDegree.get(s.endNodeId()), 1)) outerEnds.add(s.endPoint());
        }

        Gleispunkt a = !outerEnds.isEmpty() ? outerEnds.getFirst() : segments.getFirst().startPoint();
        Gleispunkt b = outerEnds.size() >= 2 ? outerEnds.getLast() : segments.getLast().endPoint();
        TrackLookup.ConnectionData conn = lookup.connect(dimension, a, b);
        if (conn != null) return new Gleis(api.id(), api.name(), dimension, conn.start(), conn.end(), conn.length());

        // Fallback, falls ein Segment in der Liste vom Rest getrennt liegt
        TrackLookup.SegmentData first = segments.getFirst();
        TrackLookup.ConnectionData singleConn = lookup.connect(dimension, first.startPoint(), first.endPoint());
        if (singleConn != null) {
            return new Gleis(api.id(), api.name(), dimension, singleConn.start(), singleConn.end(), singleConn.length());
        }
        return new Gleis(api.id(), api.name(), dimension, first.startPoint(), first.endPoint(), first.length());
    }

    private static Map<String, List<Route>> parseRoutes(List<ApiRoute> apiRoutes, Map<String, Abstellung> abstellungen,
                                                        TrackLookup lookup, int[] skippedStops) {
        Map<String, List<Route>> byStrecke = new LinkedHashMap<>();
        if (apiRoutes == null) return byStrecke;
        Set<String> seenNumbers = new HashSet<>();
        for (ApiRoute api : apiRoutes) {
            if (api == null || isBlank(api.number()) || isBlank(api.name())) continue;
            if (!seenNumbers.add(api.number())) {
                LOGGER.warn("[CoreMod] Doppelte trainOS-Routennummer übersprungen: {}", api.number());
                continue;
            }
            String streckeName = isBlank(api.strecke()) ? api.name() : api.strecke();
            String dimension = isBlank(api.dimension()) ? DEFAULT_DIMENSION : api.dimension();
            Abstellung abstellung = isBlank(api.abstellung()) ? null : abstellungen.get(api.abstellung());
            List<Haltepunkt> stops = resolveStops(api, dimension, abstellung, lookup, skippedStops);
            Route route = new Route(
                    api.number(),
                    api.name(),
                    api.garnitur() == null ? "" : api.garnitur(),
                    api.abstellung() == null ? "" : api.abstellung(),
                    List.copyOf(stops)
            );
            byStrecke.computeIfAbsent(streckeName, ignored -> new ArrayList<>()).add(route);
        }
        return byStrecke;
    }

    private static List<Haltepunkt> resolveStops(ApiRoute route, String dimension, Abstellung abstellung,
                                                 TrackLookup lookup, int[] skippedStops) {
        if (route.stops() == null || route.stops().isEmpty()) return List.of();
        List<Gleispunkt> anchors = new ArrayList<>();
        if (abstellung != null) {
            for (Gleis g : abstellung.gleise()) {
                if (dimension.equals(g.dimension())) anchors.add(g.start());
            }
        }

        List<Haltepunkt> stops = new ArrayList<>();
        for (ApiStop apiStop : route.stops()) {
            if (apiStop == null || isBlank(apiStop.name())) continue;
            TrackLookup.SegmentData chosen = pickStopSegment(apiStop, dimension, anchors, lookup);
            if (chosen == null) {
                skippedStops[0]++;
                LOGGER.warn("[CoreMod] Halt '{}' der Route {} ({}) hat kein gültiges MR-Segment.",
                        apiStop.name(), route.number(), route.name());
                continue;
            }
            stops.add(new Haltepunkt(apiStop.name(), dimension, chosen.midPoint()));
            anchors = List.of(chosen.midPoint());
        }
        return stops;
    }

    private static TrackLookup.SegmentData pickStopSegment(ApiStop stop, String dimension,
                                                           List<Gleispunkt> anchors, TrackLookup lookup) {
        Set<String> candidates = new LinkedHashSet<>();
        if (!isBlank(stop.segment())) candidates.add(stop.segment());
        if (stop.fallback() != null) {
            for (String fb : stop.fallback()) {
                if (!isBlank(fb)) candidates.add(fb);
            }
        }

        TrackLookup.SegmentData firstValid = null;
        for (String segId : candidates) {
            TrackLookup.SegmentData data = lookup.segment(dimension, segId);
            if (data == null) continue;
            if (firstValid == null) firstValid = data;
            if (anchors.isEmpty()) return data;
            for (Gleispunkt anchor : anchors) {
                if (lookup.connect(dimension, anchor, data.midPoint()) != null) return data;
            }
        }
        return firstValid;
    }

    private static List<Garnitur> mergeGarnituren(List<Garnitur> existing, List<Garnitur> imported) {
        Map<String, Garnitur> byId = new LinkedHashMap<>();
        for (Garnitur g : existing) byId.put(g.id(), g);
        for (Garnitur g : imported) byId.put(g.id(), g);
        return List.copyOf(byId.values());
    }

    private static List<Abstellung> mergeAbstellungen(List<Abstellung> existing, List<Abstellung> imported) {
        Map<String, Abstellung> byId = new LinkedHashMap<>();
        for (Abstellung a : existing) byId.put(a.id(), a);
        for (Abstellung a : imported) byId.put(a.id(), a);
        return List.copyOf(byId.values());
    }

    private static List<Strecke> mergeStrecken(List<Strecke> existing, Map<String, List<Route>> importedByStrecke) {
        Set<String> importedNumbers = new HashSet<>();
        for (List<Route> list : importedByStrecke.values()) {
            for (Route r : list) importedNumbers.add(r.number());
        }

        Map<String, Map<String, Route>> byStrecke = new LinkedHashMap<>();
        for (Strecke s : existing) {
            Map<String, Route> routes = new LinkedHashMap<>();
            for (Route r : s.routes()) {
                if (!importedNumbers.contains(r.number())) routes.put(r.number(), r);
            }
            if (!routes.isEmpty() || importedByStrecke.containsKey(s.name())) {
                byStrecke.put(s.name(), routes);
            }
        }
        for (Map.Entry<String, List<Route>> entry : importedByStrecke.entrySet()) {
            Map<String, Route> routes = byStrecke.computeIfAbsent(entry.getKey(), ignored -> new LinkedHashMap<>());
            for (Route r : entry.getValue()) routes.put(r.number(), r);
        }

        return byStrecke.entrySet().stream()
                .filter(e -> !e.getValue().isEmpty())
                .map(e -> new Strecke(e.getKey(), List.copyOf(e.getValue().values())))
                .toList();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
