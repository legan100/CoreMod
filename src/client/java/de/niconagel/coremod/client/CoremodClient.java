package de.niconagel.coremod.client;

import de.niconagel.coremod.client.environment.ClientEnvironmentState;
import io.netty.buffer.ByteBuf;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.joml.Vector3f;

import java.util.List;

/**
 * Client-Teil von CoreMod: Hauptmenü und Editoren. Alles öffnet sich ausschließlich auf Anweisung des Servers,
 * auf Servern ohne CoreMod (und im Einzelspieler) macht die Mod also nichts. Ausnahmen: {@link Startbildschirm}, {@link ContentSync}
 * und {@link DhSync} (nur mit Distant Horizons).
 */
@Mod(value = CoremodClient.MOD_ID, dist = Dist.CLIENT)
public final class CoremodClient {

    public static final String MOD_ID = "coremod_client";

    public CoremodClient(IEventBus modBus) {
        ContentSync.start();
        ModVersionCheck.start();
        if (ModList.get().isLoaded("distanthorizons")) DhSync.init();
        ClientWindowLight.init(modBus);
        modBus.addListener(CoremodClient::registerPayloads);
    }

    // Kanäle, Version und Aufbau müssen zu MainMenuNetwork in der Server-Mod passen

    private static final StreamCodec<ByteBuf, List<Vector3f>> LINE = ByteBufCodecs.VECTOR3F.apply(ByteBufCodecs.list());

    /** Ein wählbarer Job. {@code id} geht beim Wählen an den Server zurück. */
    public record JobEntry(String id, String name, String description) {
        static final StreamCodec<ByteBuf, JobEntry> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, JobEntry::id,
                ByteBufCodecs.STRING_UTF8, JobEntry::name,
                ByteBufCodecs.STRING_UTF8, JobEntry::description,
                JobEntry::new);
    }

    /** Punkt auf einer MR-Spline; die Koordinaten sind zur Anzeige. */
    public record Gleispunkt(String segment, double distance, boolean facing, double x, double y, double z) {
        static final StreamCodec<ByteBuf, Gleispunkt> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Gleispunkt::segment,
                ByteBufCodecs.DOUBLE, Gleispunkt::distance,
                ByteBufCodecs.BOOL, Gleispunkt::facing,
                ByteBufCodecs.DOUBLE, Gleispunkt::x,
                ByteBufCodecs.DOUBLE, Gleispunkt::y,
                ByteBufCodecs.DOUBLE, Gleispunkt::z,
                Gleispunkt::new);
    }

    /** Halt einer Route, in der Welt gesetzt. */
    public record Haltepunkt(String name, String dimension, Gleispunkt punkt) {
        static final StreamCodec<ByteBuf, Haltepunkt> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Haltepunkt::name,
                ByteBufCodecs.STRING_UTF8, Haltepunkt::dimension,
                Gleispunkt.CODEC, Haltepunkt::punkt,
                Haltepunkt::new);
    }

    /**
     * Fahrt eines Triebfahrzeugführers.
     *
     * @param number     TrainOS-Routennummer, dreistellig
     * @param name       z.B. "RE10"
     * @param garnitur   ID der Garnitur, "" = keine
     * @param abstellung ID der Abstellung, in der der Zug eingesetzt wird, "" = keine
     * @param stops      Haltepunkte in Fahrtreihenfolge
     */
    public record Route(String number, String name, String garnitur, String abstellung, List<Haltepunkt> stops) {
        static final StreamCodec<ByteBuf, Route> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Route::number,
                ByteBufCodecs.STRING_UTF8, Route::name,
                ByteBufCodecs.STRING_UTF8, Route::garnitur,
                ByteBufCodecs.STRING_UTF8, Route::abstellung,
                Haltepunkt.CODEC.apply(ByteBufCodecs.list()), Route::stops,
                Route::new);

        /** "Nürnberg Hbf → Würzburg Hbf", der erste und letzte Halt. */
        String fromTo() {
            return stops.isEmpty() ? "keine Haltepunkte" : stops.getFirst().name() + " → " + stops.getLast().name();
        }
    }

    public record Strecke(String name, List<Route> routes) {
        static final StreamCodec<ByteBuf, List<Strecke>> LIST = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Strecke::name,
                Route.CODEC.apply(ByteBufCodecs.list()), Strecke::routes,
                Strecke::new).apply(ByteBufCodecs.list());
    }

    /** Gleis einer Abstellung: Stück Spline von start nach end, {@code length} in Metern. */
    public record Gleis(String id, String name, String dimension, Gleispunkt start, Gleispunkt end, double length) {
        static final StreamCodec<ByteBuf, Gleis> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Gleis::id,
                ByteBufCodecs.STRING_UTF8, Gleis::name,
                ByteBufCodecs.STRING_UTF8, Gleis::dimension,
                Gleispunkt.CODEC, Gleis::start,
                Gleispunkt.CODEC, Gleis::end,
                ByteBufCodecs.DOUBLE, Gleis::length,
                Gleis::new);
    }

    /** Bereich mit Gleisen, auf denen Züge eingesetzt werden können. */
    public record Abstellung(String id, String name, List<Gleis> gleise) {
        static final StreamCodec<ByteBuf, List<Abstellung>> LIST = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Abstellung::id,
                ByteBufCodecs.STRING_UTF8, Abstellung::name,
                Gleis.CODEC.apply(ByteBufCodecs.list()), Abstellung::gleise,
                Abstellung::new).apply(ByteBufCodecs.list());

        /** @return der Name oder null, wenn es die Abstellung nicht (mehr) gibt */
        static String name(List<Abstellung> abstellungen, String id) {
            return abstellungen.stream().filter(abstellung -> abstellung.id().equals(id)).map(Abstellung::name).findFirst().orElse(null);
        }
    }

    /** Wo der Fahrdienstleiter erscheint, mit Blickrichtung. */
    public record Spawn(double x, double y, double z, float yaw, float pitch) {
        static final StreamCodec<ByteBuf, Spawn> CODEC = StreamCodec.composite(
                ByteBufCodecs.DOUBLE, Spawn::x,
                ByteBufCodecs.DOUBLE, Spawn::y,
                ByteBufCodecs.DOUBLE, Spawn::z,
                ByteBufCodecs.FLOAT, Spawn::yaw,
                ByteBufCodecs.FLOAT, Spawn::pitch,
                Spawn::new);
    }

    /** Begehbarer Bereich eines Stellwerks: Quader aus ganzen Blöcken, beide Ecken eingeschlossen. */
    public record Bereich(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        static final StreamCodec<ByteBuf, Bereich> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Bereich::minX,
                ByteBufCodecs.VAR_INT, Bereich::minY,
                ByteBufCodecs.VAR_INT, Bereich::minZ,
                ByteBufCodecs.VAR_INT, Bereich::maxX,
                ByteBufCodecs.VAR_INT, Bereich::maxY,
                ByteBufCodecs.VAR_INT, Bereich::maxZ,
                Bereich::new);

        /** "12 × 4 × 8" */
        String size() {
            return (maxX - minX + 1) + " × " + (maxY - minY + 1) + " × " + (maxZ - minZ + 1);
        }
    }

    /** Stellwerk für Fahrdienstleiter. */
    public record Stellwerk(String id, String name, String dimension, Spawn spawn, Bereich bereich) {
        static final StreamCodec<ByteBuf, List<Stellwerk>> LIST = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Stellwerk::id,
                ByteBufCodecs.STRING_UTF8, Stellwerk::name,
                ByteBufCodecs.STRING_UTF8, Stellwerk::dimension,
                Spawn.CODEC, Stellwerk::spawn,
                Bereich.CODEC, Stellwerk::bereich,
                Stellwerk::new).apply(ByteBufCodecs.list());
    }

    // ---------------------------------------------------------------- Hauptmenü

    /** Server → Client: Hauptmenü öffnen bzw. die wählbaren Jobs aktualisieren. Strecken usw. nur für Triebfahrzeugführer. */
    public record OpenMenu(List<JobEntry> jobs, List<Strecke> strecken, Zugdaten zugdaten, List<Abstellung> abstellungen,
                           List<Stellwerk> stellwerke) implements CustomPacketPayload {
        public static final Type<OpenMenu> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "open_main_menu"));
        public static final StreamCodec<ByteBuf, OpenMenu> CODEC = StreamCodec.composite(
                JobEntry.CODEC.apply(ByteBufCodecs.list()), OpenMenu::jobs,
                Strecke.LIST, OpenMenu::strecken,
                Zugdaten.CODEC, OpenMenu::zugdaten,
                Abstellung.LIST, OpenMenu::abstellungen,
                Stellwerk.LIST, OpenMenu::stellwerke,
                OpenMenu::new);

        @Override
        public Type<OpenMenu> type() {
            return TYPE;
        }
    }

    /** Client → Server: Job gewählt, beim Triebfahrzeugführer mit TrainOS-Routennummer, sonst "". */
    public record Play(String job, String route) implements CustomPacketPayload {
        public static final Type<Play> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "play"));
        public static final StreamCodec<ByteBuf, Play> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Play::job,
                ByteBufCodecs.STRING_UTF8, Play::route,
                Play::new);

        @Override
        public Type<Play> type() {
            return TYPE;
        }
    }

    /** Server → Client: Job-Wahl angenommen, der Spieler ist am Ziel; siehe {@link MainMenuClient#play}. */
    public record Started() implements CustomPacketPayload {
        public static final Started INSTANCE = new Started();
        public static final Type<Started> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "started"));
        public static final StreamCodec<ByteBuf, Started> CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<Started> type() {
            return TYPE;
        }
    }

    /** Server → Client: Fahrt zu Ende, abblenden; zurück ins Menü holt der Server, siehe {@link Abblende}. */
    public record FadeToMenu() implements CustomPacketPayload {
        public static final FadeToMenu INSTANCE = new FadeToMenu();
        public static final Type<FadeToMenu> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "fade_to_menu"));
        public static final StreamCodec<ByteBuf, FadeToMenu> CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<FadeToMenu> type() {
            return TYPE;
        }
    }

    /** Client → Server: Spieler möchte zurück ins Server-Hauptmenü (z. B. über ESC-Menü). */
    public record ReturnToMenu() implements CustomPacketPayload {
        public static final ReturnToMenu INSTANCE = new ReturnToMenu();
        public static final Type<ReturnToMenu> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "return_to_menu"));
        public static final StreamCodec<ByteBuf, ReturnToMenu> CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<ReturnToMenu> type() {
            return TYPE;
        }
    }

    /** Server → Client: Halte der laufenden Fahrt, siehe {@link Haltanzeige}. Keine Halte = keine Fahrt (mehr). */
    public record FahrtState(List<Marker> stops, List<Boolean> done) implements CustomPacketPayload {
        static final FahrtState NONE = new FahrtState(List.of(), List.of());
        public static final Type<FahrtState> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "fahrt_state"));
        public static final StreamCodec<ByteBuf, FahrtState> CODEC = StreamCodec.composite(
                Marker.CODEC.apply(ByteBufCodecs.list()), FahrtState::stops,
                ByteBufCodecs.BOOL.apply(ByteBufCodecs.list()), FahrtState::done,
                FahrtState::new);

        @Override
        public Type<FahrtState> type() {
            return TYPE;
        }
    }

    // ---------------------------------------------------------------- Editoren

    /**
     * Server → Client: einen der Editoren öffnen (/mainmenu routes, … trains, … spawns).
     *
     * @param broken IDs der Gleise, deren Spline es nicht mehr gibt
     */
    public record OpenEditor(int editor, List<Strecke> strecken, Zugdaten zugdaten, List<Abstellung> abstellungen,
                             List<String> broken, List<Stellwerk> stellwerke) implements CustomPacketPayload {
        static final int ROUTES = 0;
        static final int TRAINS = 1;
        static final int SPAWNS = 2;

        public static final Type<OpenEditor> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "open_editor"));
        public static final StreamCodec<ByteBuf, OpenEditor> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, OpenEditor::editor,
                Strecke.LIST, OpenEditor::strecken,
                Zugdaten.CODEC, OpenEditor::zugdaten,
                Abstellung.LIST, OpenEditor::abstellungen,
                ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), OpenEditor::broken,
                Stellwerk.LIST, OpenEditor::stellwerke,
                OpenEditor::new);

        @Override
        public Type<OpenEditor> type() {
            return TYPE;
        }
    }

    /** Client → Server: alle Strecken nach einer Änderung im Routen-Editor. */
    public record SaveStrecken(List<Strecke> strecken) implements CustomPacketPayload {
        public static final Type<SaveStrecken> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "save_strecken"));
        public static final StreamCodec<ByteBuf, SaveStrecken> CODEC = Strecke.LIST.map(SaveStrecken::new, SaveStrecken::strecken);

        @Override
        public Type<SaveStrecken> type() {
            return TYPE;
        }
    }

    /** Client → Server: alle Garnituren nach einer Änderung im Zug-Editor. */
    public record SaveGarnituren(List<Zugdaten.Garnitur> garnituren) implements CustomPacketPayload {
        public static final Type<SaveGarnituren> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "save_garnituren"));
        public static final StreamCodec<ByteBuf, SaveGarnituren> CODEC = Zugdaten.GARNITUREN.map(SaveGarnituren::new, SaveGarnituren::garnituren);

        @Override
        public Type<SaveGarnituren> type() {
            return TYPE;
        }
    }

    /** Client → Server: alle Abstellungen nach einer Änderung im Abstellungs-Editor. */
    public record SaveAbstellungen(List<Abstellung> abstellungen) implements CustomPacketPayload {
        public static final Type<SaveAbstellungen> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "save_abstellungen"));
        public static final StreamCodec<ByteBuf, SaveAbstellungen> CODEC = Abstellung.LIST.map(SaveAbstellungen::new, SaveAbstellungen::abstellungen);

        @Override
        public Type<SaveAbstellungen> type() {
            return TYPE;
        }
    }

    // ---------------------------------------------------------------- Punkte in der Welt setzen (Weltauswahl)

    /** Client → Server: neues Gleis für die Abstellung per Rechtsklick setzen. */
    public record StartGleis(String abstellung, String name) implements CustomPacketPayload {
        public static final Type<StartGleis> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "start_gleis"));
        public static final StreamCodec<ByteBuf, StartGleis> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, StartGleis::abstellung,
                ByteBufCodecs.STRING_UTF8, StartGleis::name,
                StartGleis::new);

        @Override
        public Type<StartGleis> type() {
            return TYPE;
        }
    }

    /** Client → Server: neue Route auf der Strecke; Haltepunkte und Abstellung folgen in der Welt. */
    public record StartRoute(String strecke, String name, String number, String garnitur) implements CustomPacketPayload {
        public static final Type<StartRoute> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "start_route"));
        public static final StreamCodec<ByteBuf, StartRoute> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, StartRoute::strecke,
                ByteBufCodecs.STRING_UTF8, StartRoute::name,
                ByteBufCodecs.STRING_UTF8, StartRoute::number,
                ByteBufCodecs.STRING_UTF8, StartRoute::garnitur,
                StartRoute::new);

        @Override
        public Type<StartRoute> type() {
            return TYPE;
        }
    }

    /** Client → Server: Klick in der Welt, siehe {@link Weltauswahl}; {@code name} = Name des Haltepunkts, sonst "". */
    public record AuswahlClick(Vector3f point, int action, String name) implements CustomPacketPayload {
        public static final Type<AuswahlClick> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "auswahl_click"));
        public static final StreamCodec<ByteBuf, AuswahlClick> CODEC = StreamCodec.composite(
                ByteBufCodecs.VECTOR3F, AuswahlClick::point,
                ByteBufCodecs.VAR_INT, AuswahlClick::action,
                ByteBufCodecs.STRING_UTF8, AuswahlClick::name,
                AuswahlClick::new);

        @Override
        public Type<AuswahlClick> type() {
            return TYPE;
        }
    }

    /** Beschrifteter Punkt in der Welt. */
    public record Marker(Vector3f position, String label) {
        static final StreamCodec<ByteBuf, Marker> CODEC = StreamCodec.composite(
                ByteBufCodecs.VECTOR3F, Marker::position,
                ByteBufCodecs.STRING_UTF8, Marker::label,
                Marker::new);
    }

    /** Server → Client: Stand der Weltauswahl, siehe {@link Weltauswahl}. {@code mode} 0 beendet sie. */
    public record AuswahlState(int mode, String title, List<List<Vector3f>> network, List<List<Vector3f>> own,
                               List<List<Vector3f>> others, List<Marker> markers) implements CustomPacketPayload {
        static final AuswahlState INACTIVE = new AuswahlState(0, "", List.of(), List.of(), List.of(), List.of());

        public static final Type<AuswahlState> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "auswahl_state"));
        public static final StreamCodec<ByteBuf, AuswahlState> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, AuswahlState::mode,
                ByteBufCodecs.STRING_UTF8, AuswahlState::title,
                LINE.apply(ByteBufCodecs.list()), AuswahlState::network,
                LINE.apply(ByteBufCodecs.list()), AuswahlState::own,
                LINE.apply(ByteBufCodecs.list()), AuswahlState::others,
                Marker.CODEC.apply(ByteBufCodecs.list()), AuswahlState::markers,
                AuswahlState::new);

        @Override
        public Type<AuswahlState> type() {
            return TYPE;
        }
    }

    /** Eintrag einer Auswahlliste vom Server. */
    public record Choice(String id, String name, String detail) {
        static final StreamCodec<ByteBuf, Choice> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Choice::id,
                ByteBufCodecs.STRING_UTF8, Choice::name,
                ByteBufCodecs.STRING_UTF8, Choice::detail,
                Choice::new);
    }

    /** Server → Client: Abstellung für die neue Route wählen; nur die, von denen der Zug den ersten Halt erreicht. */
    public record ChooseAbstellung(List<Choice> choices) implements CustomPacketPayload {
        public static final Type<ChooseAbstellung> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "choose_abstellung"));
        public static final StreamCodec<ByteBuf, ChooseAbstellung> CODEC = Choice.CODEC.apply(ByteBufCodecs.list())
                .map(ChooseAbstellung::new, ChooseAbstellung::choices);

        @Override
        public Type<ChooseAbstellung> type() {
            return TYPE;
        }
    }

    /** Client → Server: gewählte Abstellung für die neue Route. */
    public record AbstellungChosen(String id) implements CustomPacketPayload {
        public static final Type<AbstellungChosen> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "abstellung_chosen"));
        public static final StreamCodec<ByteBuf, AbstellungChosen> CODEC = ByteBufCodecs.STRING_UTF8.map(AbstellungChosen::new, AbstellungChosen::id);

        @Override
        public Type<AbstellungChosen> type() {
            return TYPE;
        }
    }

    // ---------------------------------------------------------------- Stellwerke

    /** Client → Server: alle Stellwerke nach einer Änderung im Stellwerks-Editor. */
    public record SaveStellwerke(List<Stellwerk> stellwerke) implements CustomPacketPayload {
        public static final Type<SaveStellwerke> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "save_stellwerke"));
        public static final StreamCodec<ByteBuf, SaveStellwerke> CODEC = Stellwerk.LIST.map(SaveStellwerke::new, SaveStellwerke::stellwerke);

        @Override
        public Type<SaveStellwerke> type() {
            return TYPE;
        }
    }

    /** Client → Server: Spawn und Bereich in der Welt setzen, für ein neues Stellwerk ({@code id} leer) oder ein vorhandenes. */
    public record StartStellwerk(String id, String name) implements CustomPacketPayload {
        public static final Type<StartStellwerk> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "start_stellwerk"));
        public static final StreamCodec<ByteBuf, StartStellwerk> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, StartStellwerk::id,
                ByteBufCodecs.STRING_UTF8, StartStellwerk::name,
                StartStellwerk::new);

        @Override
        public Type<StartStellwerk> type() {
            return TYPE;
        }
    }

    /** Client → Server: Taste beim Einrichten, siehe {@link BereichAuswahl}. */
    public record BereichKey(int action) implements CustomPacketPayload {
        public static final Type<BereichKey> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "bereich_key"));
        public static final StreamCodec<ByteBuf, BereichKey> CODEC = ByteBufCodecs.VAR_INT.map(BereichKey::new, BereichKey::action);

        @Override
        public Type<BereichKey> type() {
            return TYPE;
        }
    }

    /** Server → Client: Stand beim Einrichten, {@code step} 1 = Spawn, 2 = erste Ecke, 3 = zweite Ecke, 0 = fertig. */
    public record BereichState(int step, String name, List<Vector3f> spawn, List<Vector3f> corner) implements CustomPacketPayload {
        static final BereichState INACTIVE = new BereichState(0, "", List.of(), List.of());
        public static final Type<BereichState> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "bereich_state"));
        public static final StreamCodec<ByteBuf, BereichState> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, BereichState::step,
                ByteBufCodecs.STRING_UTF8, BereichState::name,
                LINE, BereichState::spawn,
                LINE, BereichState::corner,
                BereichState::new);

        @Override
        public Type<BereichState> type() {
            return TYPE;
        }
    }

    // ---------------------------------------------------------------- Fensterlicht-Konfiguration

    public record WindowLightSettings(int minLight, int maxLight, int nightOffChance,
                                      int eveningOnChance, int toggleChance, int delaySeconds) {
        static final StreamCodec<ByteBuf, WindowLightSettings> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, WindowLightSettings::minLight,
                ByteBufCodecs.VAR_INT, WindowLightSettings::maxLight,
                ByteBufCodecs.VAR_INT, WindowLightSettings::nightOffChance,
                ByteBufCodecs.VAR_INT, WindowLightSettings::eveningOnChance,
                ByteBufCodecs.VAR_INT, WindowLightSettings::toggleChance,
                ByteBufCodecs.VAR_INT, WindowLightSettings::delaySeconds,
                WindowLightSettings::new);
    }

    /** Server → Client: Konfigurationsmenü für ein platziertes Fensterlicht öffnen. */
    public record OpenWindowLightConfig(BlockPos pos, WindowLightSettings settings) implements CustomPacketPayload {
        public static final Type<OpenWindowLightConfig> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "open_window_light_config"));
        public static final StreamCodec<ByteBuf, OpenWindowLightConfig> CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, OpenWindowLightConfig::pos,
                WindowLightSettings.CODEC, OpenWindowLightConfig::settings,
                OpenWindowLightConfig::new);

        @Override
        public Type<OpenWindowLightConfig> type() {
            return TYPE;
        }
    }

    /** Client → Server: geänderte Fensterlicht-Konfiguration speichern. */
    public record SaveWindowLightConfig(BlockPos pos, WindowLightSettings settings) implements CustomPacketPayload {
        public static final Type<SaveWindowLightConfig> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "save_window_light_config"));
        public static final StreamCodec<ByteBuf, SaveWindowLightConfig> CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, SaveWindowLightConfig::pos,
                WindowLightSettings.CODEC, SaveWindowLightConfig::settings,
                SaveWindowLightConfig::new);

        @Override
        public Type<SaveWindowLightConfig> type() {
            return TYPE;
        }
    }

    /** Client → Server: per Mittelklick kopierte Fensterlicht-Konfiguration für neu platzierte Blöcke merken. */
    public record SaveCopiedWindowLightConfig(WindowLightSettings settings) implements CustomPacketPayload {
        public static final Type<SaveCopiedWindowLightConfig> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "save_copied_window_light_config"));
        public static final StreamCodec<ByteBuf, SaveCopiedWindowLightConfig> CODEC =
                WindowLightSettings.CODEC.map(SaveCopiedWindowLightConfig::new, SaveCopiedWindowLightConfig::settings);

        @Override
        public Type<SaveCopiedWindowLightConfig> type() {
            return TYPE;
        }
    }

    // ---------------------------------------------------------------- Umwelt (Zeit & Wetter)

    /** Server → Client: UTC-Referenzzeit, Weltursprung und aktuelles Wetter für die Position des Spielers. */
    public record EnvironmentSync(
            long serverEpochMs,
            double originLat,
            double originLon,
            boolean realWeatherEnabled,
            float rainLevel,
            float thunderLevel,
            float cloudCover,
            float fogDensity,
            float temperatureC,
            int precipitationType
    ) implements CustomPacketPayload {
        public static final Type<EnvironmentSync> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("coremod", "environment_sync"));
        public static final StreamCodec<ByteBuf, EnvironmentSync> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeLong(p.serverEpochMs());
                    buf.writeDouble(p.originLat());
                    buf.writeDouble(p.originLon());
                    buf.writeBoolean(p.realWeatherEnabled());
                    buf.writeFloat(p.rainLevel());
                    buf.writeFloat(p.thunderLevel());
                    buf.writeFloat(p.cloudCover());
                    buf.writeFloat(p.fogDensity());
                    buf.writeFloat(p.temperatureC());
                    buf.writeByte(p.precipitationType());
                },
                buf -> new EnvironmentSync(
                        buf.readLong(),
                        buf.readDouble(),
                        buf.readDouble(),
                        buf.readBoolean(),
                        buf.readFloat(),
                        buf.readFloat(),
                        buf.readFloat(),
                        buf.readFloat(),
                        buf.readFloat(),
                        buf.readByte()
                )
        );

        @Override
        public Type<EnvironmentSync> type() {
            return TYPE;
        }
    }

    // ---------------------------------------------------------------- Empfangen

    /** Abbrechen bleibt in der Welt bei den Haltepunkten, der Server wartet weiter. */
    private static void chooseAbstellung(List<Choice> choices) {
        List<PickerScreen.Option> options = choices.stream()
                .map(choice -> new PickerScreen.Option(choice.id(), Component.literal(choice.name()),
                        TreeEditorScreen.gray(choice.detail()), ""))
                .toList();
        Minecraft.getInstance().setScreen(new PickerScreen(null, "Abstellung für den Zug wählen", options, "Auswählen", false,
                id -> PacketDistributor.sendToServer(new AbstellungChosen(id))));
    }

    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        // optional: Server ohne CoreMod lassen sich trotzdem betreten
        PayloadRegistrar registrar = event.registrar("15").optional();

        // Stellwerke
        registrar.playToServer(SaveStellwerke.TYPE, SaveStellwerke.CODEC, (payload, context) -> {
            // kommt nur beim Server an
        });
        registrar.playToServer(StartStellwerk.TYPE, StartStellwerk.CODEC, (payload, context) -> {
            // kommt nur beim Server an
        });
        registrar.playToServer(BereichKey.TYPE, BereichKey.CODEC, (payload, context) -> {
            // kommt nur beim Server an
        });
        registrar.playToClient(BereichState.TYPE, BereichState.CODEC, (payload, context) -> BereichAuswahl.update(payload));

        registrar.playToClient(Started.TYPE, Started.CODEC, (payload, context) -> MainMenuClient.started());
        registrar.playToClient(FadeToMenu.TYPE, FadeToMenu.CODEC, (payload, context) -> Abblende.toMenu());
        registrar.playToClient(FahrtState.TYPE, FahrtState.CODEC, (payload, context) -> Haltanzeige.update(payload));

        // Hauptmenü
        registrar.playToClient(OpenMenu.TYPE, OpenMenu.CODEC,
                (payload, context) -> MainMenuClient.open(payload.jobs(), payload.strecken(), payload.zugdaten(), payload.abstellungen(), payload.stellwerke()));
        registrar.playToServer(Play.TYPE, Play.CODEC, (payload, context) -> {
            // kommt nur beim Server an
        });
        registrar.playToServer(ReturnToMenu.TYPE, ReturnToMenu.CODEC, (payload, context) -> {
            // kommt nur beim Server an
        });

        // Editoren
        registrar.playToClient(OpenEditor.TYPE, OpenEditor.CODEC, (payload, context) -> Minecraft.getInstance().setScreen(switch (payload.editor()) {
            case OpenEditor.ROUTES -> new RouteEditorScreen(payload.strecken(), payload.zugdaten(), payload.abstellungen());
            case OpenEditor.TRAINS -> new TrainEditorScreen(payload.strecken(), payload.zugdaten());
            case OpenEditor.SPAWNS -> new SpawnEditorScreen(payload.abstellungen(), payload.broken());
            default -> new StellwerkEditorScreen(payload.stellwerke());
        }));
        registrar.playToServer(SaveStrecken.TYPE, SaveStrecken.CODEC, (payload, context) -> {
            // kommt nur beim Server an
        });
        registrar.playToServer(SaveGarnituren.TYPE, SaveGarnituren.CODEC, (payload, context) -> {
            // kommt nur beim Server an
        });
        registrar.playToServer(SaveAbstellungen.TYPE, SaveAbstellungen.CODEC, (payload, context) -> {
            // kommt nur beim Server an
        });

        // Weltauswahl
        registrar.playToServer(StartGleis.TYPE, StartGleis.CODEC, (payload, context) -> {
            // kommt nur beim Server an
        });
        registrar.playToServer(StartRoute.TYPE, StartRoute.CODEC, (payload, context) -> {
            // kommt nur beim Server an
        });
        registrar.playToServer(AuswahlClick.TYPE, AuswahlClick.CODEC, (payload, context) -> {
            // kommt nur beim Server an
        });
        registrar.playToServer(AbstellungChosen.TYPE, AbstellungChosen.CODEC, (payload, context) -> {
            // kommt nur beim Server an
        });
        registrar.playToClient(AuswahlState.TYPE, AuswahlState.CODEC, (payload, context) -> Weltauswahl.update(payload));
        registrar.playToClient(ChooseAbstellung.TYPE, ChooseAbstellung.CODEC, (payload, context) -> chooseAbstellung(payload.choices()));

        // Fensterlicht-Konfiguration
        registrar.playToClient(OpenWindowLightConfig.TYPE, OpenWindowLightConfig.CODEC,
                (payload, context) -> Minecraft.getInstance().setScreen(new WindowLightConfigScreen(payload)));
        registrar.playToServer(SaveWindowLightConfig.TYPE, SaveWindowLightConfig.CODEC, (payload, context) -> {
            // kommt nur beim Server an
        });
        registrar.playToServer(SaveCopiedWindowLightConfig.TYPE, SaveCopiedWindowLightConfig.CODEC, (payload, context) -> {
            // kommt nur beim Server an
        });

        // Umwelt (Zeit & Wetter)
        registrar.playToClient(EnvironmentSync.TYPE, EnvironmentSync.CODEC,
                (payload, context) -> ClientEnvironmentState.onSyncPacket(payload));
    }
}
