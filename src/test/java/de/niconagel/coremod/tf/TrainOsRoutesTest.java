package de.niconagel.coremod.tf;

import com.google.gson.Gson;
import de.niconagel.coremod.tf.Abstellungen.Abstellung;
import de.niconagel.coremod.tf.Abstellungen.Gleis;
import de.niconagel.coremod.tf.Abstellungen.Gleispunkt;
import de.niconagel.coremod.tf.Garnituren.Fahrzeug;
import de.niconagel.coremod.tf.Garnituren.Garnitur;
import de.niconagel.coremod.tf.Strecken.Haltepunkt;
import de.niconagel.coremod.tf.Strecken.Route;
import de.niconagel.coremod.tf.Strecken.Strecke;
import de.niconagel.coremod.tf.TrainOsRoutes.ImportOutcome;
import de.niconagel.coremod.tf.TrainOsRoutes.Payload;
import de.niconagel.coremod.tf.TrainOsRoutes.TrackLookup;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TrainOsRoutesTest {

    private static final Gson GSON = new Gson();
    private static final String DIM = "minecraft:overworld";

    @Test
    void importsGarniturenMultiSegmentGleisAndFallbackStops() {
        String json = """
                {
                  "garnituren": [
                    {
                      "id": "2",
                      "name": "622 x2",
                      "vehicles": [
                        {"type": "locomotives/lint54_a", "reversed": false},
                        {"type": "locomotives/lint54_b", "reversed": true}
                      ]
                    }
                  ],
                  "abstellungen": [
                    {
                      "id": "1",
                      "name": "Forchheim Abstellung",
                      "gleise": [
                        {
                          "id": "1-0",
                          "name": "Gleis 1",
                          "dimension": "minecraft:overworld",
                          "segments": ["seg_a", "seg_b", "seg_c"]
                        }
                      ]
                    }
                  ],
                  "routes": [
                    {
                      "number": "901",
                      "name": "RB 22",
                      "strecke": "DFS",
                      "garnitur": "2",
                      "abstellung": "1",
                      "dimension": "minecraft:overworld",
                      "stops": [
                        {"name": "Ebermannstadt", "segment": "seg_missing", "fallback": ["seg_stop1_unreachable", "seg_stop1"]},
                        {"name": "Streitberg", "segment": "seg_stop2", "fallback": []}
                      ]
                    }
                  ]
                }
                """;

        FakeLookup lookup = new FakeLookup();
        lookup.addSegment("seg_a", "n0", "n1", 40.0, 0, 64, 0);
        lookup.addSegment("seg_b", "n1", "n2", 50.0, 40, 64, 0);
        lookup.addSegment("seg_c", "n2", "n3", 60.0, 90, 64, 0);
        lookup.addSegment("seg_stop1_unreachable", "n10", "n11", 30.0, 100, 64, 100);
        lookup.addSegment("seg_stop1", "n3", "n4", 80.0, 200, 64, 0);
        lookup.addSegment("seg_stop2", "n4", "n5", 70.0, 300, 64, 0);

        // Multi-segment chain endpoints: seg_a start (dist 0, node n0) -> seg_c end (dist 60, node n3)
        lookup.allowConnect("seg_a", 0.0, "seg_c", 60.0, true, false, 150.0);
        // First stop reachability prefers seg_stop1 over seg_stop1_unreachable
        lookup.allowConnect("seg_a", 0.0, "seg_stop1", 40.0, true, true, 190.0);
        lookup.allowConnect("seg_stop1", 40.0, "seg_stop2", 35.0, true, true, 75.0);

        Payload payload = GSON.fromJson(json, Payload.class);
        ImportOutcome outcome = TrainOsRoutes.importData(payload, List.of(), List.of(), List.of(), lookup);

        assertTrue(outcome.result().changed());
        assertEquals(1, outcome.result().garnituren());
        assertEquals(1, outcome.result().abstellungen());
        assertEquals(1, outcome.result().routes());
        assertEquals(0, outcome.result().skippedGleise());
        assertEquals(0, outcome.result().skippedStops());

        assertEquals(List.of(new Garnitur("2", "622 x2", List.of(
                new Fahrzeug("locomotives/lint54_a", false),
                new Fahrzeug("locomotives/lint54_b", true)))), outcome.garnituren());

        Gleis gleis = outcome.abstellungen().getFirst().gleise().getFirst();
        assertEquals("1-0", gleis.id());
        assertEquals("seg_a", gleis.start().segment());
        assertEquals("seg_c", gleis.end().segment());
        assertEquals(150.0, gleis.length(), 1e-6);

        assertEquals(1, outcome.strecken().size());
        Strecke dfs = outcome.strecken().getFirst();
        assertEquals("DFS", dfs.name());
        assertEquals(1, dfs.routes().size());
        Route r901 = dfs.routes().getFirst();
        assertEquals("901", r901.number());
        assertEquals("2", r901.garnitur());
        assertEquals("1", r901.abstellung());
        assertEquals(List.of("Ebermannstadt", "Streitberg"), r901.stops().stream().map(Haltepunkt::name).toList());
        assertEquals("seg_stop1", r901.stops().get(0).punkt().segment());
        assertEquals(40.0, r901.stops().get(0).punkt().distance(), 1e-6);
        assertEquals("seg_stop2", r901.stops().get(1).punkt().segment());
        assertEquals(35.0, r901.stops().get(1).punkt().distance(), 1e-6);

        // Idempotent second run reports changed = false
        ImportOutcome second = TrainOsRoutes.importData(payload, outcome.garnituren(), outcome.abstellungen(), outcome.strecken(), lookup);
        assertFalse(second.result().changed());
    }

    @Test
    void preservesManualEntriesUpdatesMovedRoutesAndCountsSkipped() {
        Gleispunkt p = new Gleispunkt("local_seg", 5.0, true, 1, 2, 3);
        List<Garnitur> existingGarnituren = List.of(
                new Garnitur("manual-g", "Handzug", List.of(new Fahrzeug("loco", false))),
                new Garnitur("1", "Alt", List.of(new Fahrzeug("old", false))));
        List<Abstellung> existingAbstellungen = List.of(
                new Abstellung("manual-a", "Handabstellung", List.of(new Gleis("mg", "G1", DIM, p, p, 10))));
        List<Strecke> existingStrecken = List.of(
                new Strecke("OldStrecke", List.of(new Route("901", "Alt", "1", "manual-a", List.of()))),
                new Strecke("ManualStrecke", List.of(new Route("777", "Sonderzug", "manual-g", "manual-a", List.of()))));

        String json = """
                {
                  "garnituren": [
                    {"id": "1", "name": "Neu", "vehicles": [{"type": "new_loco", "reversed": false}]}
                  ],
                  "abstellungen": [
                    {
                      "id": "2",
                      "name": "Nord",
                      "gleise": [
                        {"id": "2-0", "name": "Kaputt", "dimension": "minecraft:overworld", "segments": ["does_not_exist"]},
                        {"id": "2-1", "name": "Einzel", "dimension": "minecraft:overworld", "segments": ["seg_single"]}
                      ]
                    }
                  ],
                  "routes": [
                    {
                      "number": "901",
                      "name": "RB 22",
                      "strecke": "NewStrecke",
                      "garnitur": "1",
                      "abstellung": "2",
                      "dimension": "minecraft:overworld",
                      "stops": [
                        {"name": "Unbekannt", "segment": "missing", "fallback": []},
                        {"name": "Ziel", "segment": "seg_goal", "fallback": []}
                      ]
                    },
                    {
                      "number": "901",
                      "name": "Duplikat",
                      "strecke": "NewStrecke",
                      "garnitur": "1",
                      "abstellung": "2",
                      "dimension": "minecraft:overworld",
                      "stops": []
                    }
                  ]
                }
                """;

        FakeLookup lookup = new FakeLookup();
        lookup.addSegment("seg_single", "a", "b", 120.0, 0, 64, 0);
        lookup.addSegment("seg_goal", "c", "d", 44.0, 50, 64, 0);
        lookup.allowConnect("seg_single", 0.0, "seg_single", 120.0, true, true, 120.0);

        ImportOutcome outcome = TrainOsRoutes.importData(
                GSON.fromJson(json, Payload.class), existingGarnituren, existingAbstellungen, existingStrecken, lookup);

        assertTrue(outcome.result().changed());
        assertEquals(1, outcome.result().skippedGleise());
        assertEquals(1, outcome.result().skippedStops());
        assertEquals(1, outcome.result().routes());

        assertEquals(2, outcome.garnituren().size());
        assertEquals("Handzug", outcome.garnituren().get(0).name());
        assertEquals("Neu", outcome.garnituren().get(1).name());

        assertEquals(2, outcome.abstellungen().size());
        assertEquals(1, outcome.abstellungen().get(1).gleise().size());
        assertEquals("2-1", outcome.abstellungen().get(1).gleise().getFirst().id());

        // OldStrecke was emptied because 901 moved to NewStrecke; ManualStrecke stayed
        assertEquals(List.of("ManualStrecke", "NewStrecke"), outcome.strecken().stream().map(Strecke::name).toList());
        Route moved = outcome.strecken().get(1).routes().getFirst();
        assertEquals("RB 22", moved.name());
        assertEquals(List.of("Ziel"), moved.stops().stream().map(Haltepunkt::name).toList());
    }

    private static final class FakeLookup implements TrackLookup {
        private final Map<String, SegmentData> segments = new HashMap<>();
        private final Map<String, ConnectionData> connections = new HashMap<>();

        void addSegment(String id, String startNode, String endNode, double len, double x, double y, double z) {
            segments.put(id, new SegmentData(
                    id, startNode, endNode,
                    new Gleispunkt(id, 0.0, true, x, y, z),
                    new Gleispunkt(id, len, true, x + len, y, z),
                    new Gleispunkt(id, len * 0.5, true, x + len * 0.5, y, z),
                    len));
        }

        void allowConnect(String segA, double distA, String segB, double distB, boolean startFacing, boolean endFacing, double len) {
            String key = key(segA, distA, segB, distB);
            ConnectionData data = new ConnectionData(
                    new Gleispunkt(segA, distA, startFacing, 0, 64, 0),
                    new Gleispunkt(segB, distB, endFacing, 0, 64, 0),
                    len);
            connections.put(key, data);
            connections.put(key(segB, distB, segA, distA), new ConnectionData(data.end(), data.start(), len));
        }

        @Override
        public SegmentData segment(String dimension, String segmentId) {
            return segments.get(segmentId);
        }

        @Override
        public ConnectionData connect(String dimension, Gleispunkt a, Gleispunkt b) {
            return connections.get(key(a.segment(), a.distance(), b.segment(), b.distance()));
        }

        private static String key(String s1, double d1, String s2, double d2) {
            return s1 + "@" + Math.round(d1 * 100) + "->" + s2 + "@" + Math.round(d2 * 100);
        }
    }
}
