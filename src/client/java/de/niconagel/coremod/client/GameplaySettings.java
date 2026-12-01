package de.niconagel.coremod.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import net.minecraft.ChatFormatting;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Spielerbezogene Client-Einstellungen für CoreMod, gespeichert unter
 * {@code config/coremod_client-gameplay.json}.
 */
public final class GameplaySettings {

    private static final Logger LOGGER = LoggerFactory.getLogger(GameplaySettings.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FILE_NAME = "coremod_client-gameplay.json";

    public static final long MENU_NOON_TICKS = 6000L;
    public static final int MIN_TEXT_SIZE = 50;
    public static final int MAX_TEXT_SIZE = 200;
    public static final int MIN_LABEL_HEIGHT = 1;
    public static final int MAX_LABEL_HEIGHT = 8;
    public static final int MIN_BEAM_HEIGHT = 16;
    public static final int MAX_BEAM_HEIGHT = 128;

    public enum GoalStops {
        ALL("all", "All Stops"),
        FIRST_ONLY("first", "First Stop Only");

        private final String id;
        private final String label;

        GoalStops(String id, String label) {
            this.id = id;
            this.label = label;
        }

        public String id() {
            return id;
        }

        public String label() {
            return label;
        }

        public static GoalStops byId(String id) {
            if (id == null) return ALL;
            for (GoalStops mode : values()) {
                if (mode.id.equalsIgnoreCase(id)) return mode;
            }
            return ALL;
        }
    }

    public enum GoalStyle {
        BEACON("beacon", "Beacon Beam"),
        POINT("point", "Small Point"),
        TEXT_ONLY("text", "Text Only"),
        NONE("none", "None");

        private final String id;
        private final String label;

        GoalStyle(String id, String label) {
            this.id = id;
            this.label = label;
        }

        public String id() {
            return id;
        }

        public String label() {
            return label;
        }

        public boolean showsBeam() {
            return this == BEACON;
        }

        public boolean showsPoint() {
            return this == POINT;
        }

        public boolean showsText(boolean textToggle) {
            return switch (this) {
                case BEACON, POINT -> textToggle;
                case TEXT_ONLY -> true;
                case NONE -> false;
            };
        }

        public static GoalStyle byId(String id) {
            if (id == null) return BEACON;
            for (GoalStyle style : values()) {
                if (style.id.equalsIgnoreCase(id)) return style;
            }
            return BEACON;
        }
    }

    public enum GoalColor {
        YELLOW("yellow", "Yellow", 0xFFFFFF55, ChatFormatting.YELLOW),
        CYAN("cyan", "Cyan", 0xFF55FFFF, ChatFormatting.AQUA),
        GREEN("green", "Green", 0xFF55FF55, ChatFormatting.GREEN),
        WHITE("white", "White", 0xFFFFFFFF, ChatFormatting.WHITE),
        RED("red", "Red", 0xFFFF5555, ChatFormatting.RED);

        private final String id;
        private final String label;
        private final int argb;
        private final ChatFormatting chatFormatting;

        GoalColor(String id, String label, int argb, ChatFormatting chatFormatting) {
            this.id = id;
            this.label = label;
            this.argb = argb;
            this.chatFormatting = chatFormatting;
        }

        public String id() {
            return id;
        }

        public String label() {
            return label;
        }

        public int argb() {
            return argb;
        }

        public int rgb() {
            return argb & 0xFFFFFF;
        }

        public ChatFormatting formatting() {
            return chatFormatting;
        }

        public static GoalColor byId(String id) {
            if (id == null) return YELLOW;
            for (GoalColor color : values()) {
                if (color.id.equalsIgnoreCase(id)) return color;
            }
            return YELLOW;
        }
    }

    public enum TimePreset {
        SERVER("server", "Server Time", -1),
        DAWN("06:00", "06:00 (Dawn)", 0),
        MORNING("09:00", "09:00 (Morning)", 3000),
        NOON("12:00", "12:00 (Noon)", 6000),
        EVENING("17:00", "17:00 (Evening)", 11000),
        DUSK("20:00", "20:00 (Dusk)", 14000),
        NIGHT("23:00", "23:00 (Night)", 17000);

        private final String id;
        private final String label;
        private final long ticks;

        TimePreset(String id, String label, long ticks) {
            this.id = id;
            this.label = label;
            this.ticks = ticks;
        }

        public String id() {
            return id;
        }

        public String label() {
            return label;
        }

        public long ticks() {
            return ticks;
        }

        public static TimePreset byId(String id) {
            if (id == null) return SERVER;
            for (TimePreset preset : values()) {
                if (preset.id.equalsIgnoreCase(id)) return preset;
            }
            return SERVER;
        }

        public static TimePreset nearest(long ticks) {
            if (ticks < 0) return SERVER;
            long normalized = Math.floorMod(ticks, 24000);
            TimePreset best = DAWN;
            long bestDiff = Long.MAX_VALUE;
            for (TimePreset preset : values()) {
                if (preset == SERVER) continue;
                long diff = Math.abs(preset.ticks - normalized);
                diff = Math.min(diff, 24000 - diff);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    best = preset;
                }
            }
            return best;
        }
    }

    public record Data(
            String stopGuides,
            String goalStyle,
            String goalColor,
            boolean showGoalText,
            boolean showGoalDistance,
            int goalTextSizePercent,
            boolean goalDistanceScaling,
            int goalLabelHeight,
            int beaconBeamHeight,
            boolean nextStopHud,
            boolean fadeTransitions,
            boolean showEditorLabels,
            boolean showSignalboxGrid,
            boolean rememberPersonalTime,
            long builderTimeTicks,
            long teamTimeTicks
    ) {
        public static Data defaults() {
            return new Data(
                    GoalStops.ALL.id(),
                    GoalStyle.BEACON.id(),
                    GoalColor.YELLOW.id(),
                    true,
                    true,
                    100,
                    true,
                    4,
                    64,
                    false,
                    true,
                    true,
                    true,
                    true,
                    -1L,
                    -1L
            );
        }

        /** Normalisiert fehlende oder außerhalb des Bereichs liegende Werte nach dem Laden aus JSON. */
        public Data sanitized() {
            return new Data(
                    GoalStops.byId(stopGuides).id(),
                    GoalStyle.byId(goalStyle).id(),
                    GoalColor.byId(goalColor).id(),
                    showGoalText,
                    showGoalDistance,
                    Math.clamp(goalTextSizePercent == 0 ? 100 : goalTextSizePercent, MIN_TEXT_SIZE, MAX_TEXT_SIZE),
                    goalDistanceScaling,
                    Math.clamp(goalLabelHeight == 0 ? 4 : goalLabelHeight, MIN_LABEL_HEIGHT, MAX_LABEL_HEIGHT),
                    Math.clamp(beaconBeamHeight == 0 ? 64 : beaconBeamHeight, MIN_BEAM_HEIGHT, MAX_BEAM_HEIGHT),
                    nextStopHud,
                    fadeTransitions,
                    showEditorLabels,
                    showSignalboxGrid,
                    rememberPersonalTime,
                    normalizeTicks(builderTimeTicks),
                    normalizeTicks(teamTimeTicks)
            );
        }

        private static long normalizeTicks(long ticks) {
            return ticks < 0 ? -1L : Math.floorMod(ticks, 24000);
        }
    }

    private static volatile Data current;

    private GameplaySettings() {
    }

    private static Path defaultFile() {
        return FMLPaths.CONFIGDIR.get().resolve(FILE_NAME);
    }

    public static Data get() {
        Data value = current;
        if (value == null) {
            value = loadFrom(defaultFile());
            current = value;
        }
        return value;
    }

    static Data loadFrom(Path file) {
        try {
            if (!Files.exists(file)) return Data.defaults();
            JsonElement element = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            if (!element.isJsonObject()) return Data.defaults();
            JsonObject merged = GSON.toJsonTree(Data.defaults()).getAsJsonObject();
            for (var entry : element.getAsJsonObject().entrySet()) {
                if (!entry.getValue().isJsonNull()) merged.add(entry.getKey(), entry.getValue());
            }
            Data parsed = GSON.fromJson(merged, Data.class);
            return parsed == null ? Data.defaults() : parsed.sanitized();
        } catch (IOException | JsonParseException e) {
            LOGGER.warn("[CoreMod] Gameplay-Einstellungen konnten nicht geladen werden, verwende Standardwerte", e);
            return Data.defaults();
        }
    }

    static void saveTo(Path file, Data data) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(data.sanitized()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.warn("[CoreMod] Gameplay-Einstellungen konnten nicht gespeichert werden", e);
        }
    }

    private static void update(java.util.function.UnaryOperator<Data> transform) {
        Data sanitized = transform.apply(get()).sanitized();
        current = sanitized;
        saveTo(defaultFile(), sanitized);
    }

    public static void resetDefaults() {
        update(d -> Data.defaults());
    }

    public static GoalStops stopGuides() {
        return GoalStops.byId(get().stopGuides());
    }

    public static void setStopGuides(GoalStops stops) {
        update(d -> new Data(stops.id(), d.goalStyle(), d.goalColor(), d.showGoalText(), d.showGoalDistance(),
                d.goalTextSizePercent(), d.goalDistanceScaling(), d.goalLabelHeight(), d.beaconBeamHeight(),
                d.nextStopHud(), d.fadeTransitions(), d.showEditorLabels(), d.showSignalboxGrid(),
                d.rememberPersonalTime(), d.builderTimeTicks(), d.teamTimeTicks()));
    }

    public static GoalStyle goalStyle() {
        return GoalStyle.byId(get().goalStyle());
    }

    public static void setGoalStyle(GoalStyle style) {
        update(d -> new Data(d.stopGuides(), style.id(), d.goalColor(), d.showGoalText(), d.showGoalDistance(),
                d.goalTextSizePercent(), d.goalDistanceScaling(), d.goalLabelHeight(), d.beaconBeamHeight(),
                d.nextStopHud(), d.fadeTransitions(), d.showEditorLabels(), d.showSignalboxGrid(),
                d.rememberPersonalTime(), d.builderTimeTicks(), d.teamTimeTicks()));
    }

    public static GoalColor goalColor() {
        return GoalColor.byId(get().goalColor());
    }

    public static void setGoalColor(GoalColor color) {
        update(d -> new Data(d.stopGuides(), d.goalStyle(), color.id(), d.showGoalText(), d.showGoalDistance(),
                d.goalTextSizePercent(), d.goalDistanceScaling(), d.goalLabelHeight(), d.beaconBeamHeight(),
                d.nextStopHud(), d.fadeTransitions(), d.showEditorLabels(), d.showSignalboxGrid(),
                d.rememberPersonalTime(), d.builderTimeTicks(), d.teamTimeTicks()));
    }

    public static boolean showGoalText() {
        return get().showGoalText();
    }

    public static void setShowGoalText(boolean value) {
        update(d -> new Data(d.stopGuides(), d.goalStyle(), d.goalColor(), value, d.showGoalDistance(),
                d.goalTextSizePercent(), d.goalDistanceScaling(), d.goalLabelHeight(), d.beaconBeamHeight(),
                d.nextStopHud(), d.fadeTransitions(), d.showEditorLabels(), d.showSignalboxGrid(),
                d.rememberPersonalTime(), d.builderTimeTicks(), d.teamTimeTicks()));
    }

    public static boolean showGoalDistance() {
        return get().showGoalDistance();
    }

    public static void setShowGoalDistance(boolean value) {
        update(d -> new Data(d.stopGuides(), d.goalStyle(), d.goalColor(), d.showGoalText(), value,
                d.goalTextSizePercent(), d.goalDistanceScaling(), d.goalLabelHeight(), d.beaconBeamHeight(),
                d.nextStopHud(), d.fadeTransitions(), d.showEditorLabels(), d.showSignalboxGrid(),
                d.rememberPersonalTime(), d.builderTimeTicks(), d.teamTimeTicks()));
    }

    public static int goalTextSizePercent() {
        return get().goalTextSizePercent();
    }

    public static void setGoalTextSizePercent(int percent) {
        update(d -> new Data(d.stopGuides(), d.goalStyle(), d.goalColor(), d.showGoalText(), d.showGoalDistance(),
                percent, d.goalDistanceScaling(), d.goalLabelHeight(), d.beaconBeamHeight(),
                d.nextStopHud(), d.fadeTransitions(), d.showEditorLabels(), d.showSignalboxGrid(),
                d.rememberPersonalTime(), d.builderTimeTicks(), d.teamTimeTicks()));
    }

    public static boolean goalDistanceScaling() {
        return get().goalDistanceScaling();
    }

    public static void setGoalDistanceScaling(boolean value) {
        update(d -> new Data(d.stopGuides(), d.goalStyle(), d.goalColor(), d.showGoalText(), d.showGoalDistance(),
                d.goalTextSizePercent(), value, d.goalLabelHeight(), d.beaconBeamHeight(),
                d.nextStopHud(), d.fadeTransitions(), d.showEditorLabels(), d.showSignalboxGrid(),
                d.rememberPersonalTime(), d.builderTimeTicks(), d.teamTimeTicks()));
    }

    public static int goalLabelHeight() {
        return get().goalLabelHeight();
    }

    public static void setGoalLabelHeight(int height) {
        update(d -> new Data(d.stopGuides(), d.goalStyle(), d.goalColor(), d.showGoalText(), d.showGoalDistance(),
                d.goalTextSizePercent(), d.goalDistanceScaling(), height, d.beaconBeamHeight(),
                d.nextStopHud(), d.fadeTransitions(), d.showEditorLabels(), d.showSignalboxGrid(),
                d.rememberPersonalTime(), d.builderTimeTicks(), d.teamTimeTicks()));
    }

    public static int beaconBeamHeight() {
        return get().beaconBeamHeight();
    }

    public static void setBeaconBeamHeight(int height) {
        update(d -> new Data(d.stopGuides(), d.goalStyle(), d.goalColor(), d.showGoalText(), d.showGoalDistance(),
                d.goalTextSizePercent(), d.goalDistanceScaling(), d.goalLabelHeight(), height,
                d.nextStopHud(), d.fadeTransitions(), d.showEditorLabels(), d.showSignalboxGrid(),
                d.rememberPersonalTime(), d.builderTimeTicks(), d.teamTimeTicks()));
    }

    public static boolean nextStopHud() {
        return get().nextStopHud();
    }

    public static void setNextStopHud(boolean value) {
        update(d -> new Data(d.stopGuides(), d.goalStyle(), d.goalColor(), d.showGoalText(), d.showGoalDistance(),
                d.goalTextSizePercent(), d.goalDistanceScaling(), d.goalLabelHeight(), d.beaconBeamHeight(),
                value, d.fadeTransitions(), d.showEditorLabels(), d.showSignalboxGrid(),
                d.rememberPersonalTime(), d.builderTimeTicks(), d.teamTimeTicks()));
    }

    public static boolean fadeTransitions() {
        return get().fadeTransitions();
    }

    public static void setFadeTransitions(boolean value) {
        update(d -> new Data(d.stopGuides(), d.goalStyle(), d.goalColor(), d.showGoalText(), d.showGoalDistance(),
                d.goalTextSizePercent(), d.goalDistanceScaling(), d.goalLabelHeight(), d.beaconBeamHeight(),
                d.nextStopHud(), value, d.showEditorLabels(), d.showSignalboxGrid(),
                d.rememberPersonalTime(), d.builderTimeTicks(), d.teamTimeTicks()));
    }

    public static boolean showEditorLabels() {
        return get().showEditorLabels();
    }

    public static void setShowEditorLabels(boolean value) {
        update(d -> new Data(d.stopGuides(), d.goalStyle(), d.goalColor(), d.showGoalText(), d.showGoalDistance(),
                d.goalTextSizePercent(), d.goalDistanceScaling(), d.goalLabelHeight(), d.beaconBeamHeight(),
                d.nextStopHud(), d.fadeTransitions(), value, d.showSignalboxGrid(),
                d.rememberPersonalTime(), d.builderTimeTicks(), d.teamTimeTicks()));
    }

    public static boolean showSignalboxGrid() {
        return get().showSignalboxGrid();
    }

    public static void setShowSignalboxGrid(boolean value) {
        update(d -> new Data(d.stopGuides(), d.goalStyle(), d.goalColor(), d.showGoalText(), d.showGoalDistance(),
                d.goalTextSizePercent(), d.goalDistanceScaling(), d.goalLabelHeight(), d.beaconBeamHeight(),
                d.nextStopHud(), d.fadeTransitions(), d.showEditorLabels(), value,
                d.rememberPersonalTime(), d.builderTimeTicks(), d.teamTimeTicks()));
    }

    public static boolean rememberPersonalTime() {
        return get().rememberPersonalTime();
    }

    public static void setRememberPersonalTime(boolean value) {
        update(d -> new Data(d.stopGuides(), d.goalStyle(), d.goalColor(), d.showGoalText(), d.showGoalDistance(),
                d.goalTextSizePercent(), d.goalDistanceScaling(), d.goalLabelHeight(), d.beaconBeamHeight(),
                d.nextStopHud(), d.fadeTransitions(), d.showEditorLabels(), d.showSignalboxGrid(),
                value, d.builderTimeTicks(), d.teamTimeTicks()));
    }

    public static long builderTimeTicks() {
        return get().builderTimeTicks();
    }

    public static void setBuilderTimeTicks(long ticks) {
        update(d -> new Data(d.stopGuides(), d.goalStyle(), d.goalColor(), d.showGoalText(), d.showGoalDistance(),
                d.goalTextSizePercent(), d.goalDistanceScaling(), d.goalLabelHeight(), d.beaconBeamHeight(),
                d.nextStopHud(), d.fadeTransitions(), d.showEditorLabels(), d.showSignalboxGrid(),
                d.rememberPersonalTime(), ticks, d.teamTimeTicks()));
    }

    public static long teamTimeTicks() {
        return get().teamTimeTicks();
    }

    public static void setTeamTimeTicks(long ticks) {
        update(d -> new Data(d.stopGuides(), d.goalStyle(), d.goalColor(), d.showGoalText(), d.showGoalDistance(),
                d.goalTextSizePercent(), d.goalDistanceScaling(), d.goalLabelHeight(), d.beaconBeamHeight(),
                d.nextStopHud(), d.fadeTransitions(), d.showEditorLabels(), d.showSignalboxGrid(),
                d.rememberPersonalTime(), d.builderTimeTicks(), ticks));
    }

    /** Nur Builder, Team und Einzelspieler dürfen ihre eigene Zeit ändern; TF, FDL und Gast (Zuschauer) immer Serverzeit. */
    public static boolean canChangeTime(boolean inMenu, String activeJob) {
        if (inMenu) return false;
        if (activeJob == null) return true;
        return "BUILDER".equalsIgnoreCase(activeJob) || "TEAM".equalsIgnoreCase(activeJob);
    }

    /** Berechnet die aktive Client-Tageszeit: Menü = 12:00 (6000), TF/FDL/Gast = Serverzeit (-1), Builder/Team = deren Einstellung. */
    public static long resolveWorldTime(boolean inMenu, String activeJob, Data saved,
                                        long sessionBuilderTicks, long sessionTeamTicks) {
        if (inMenu) return MENU_NOON_TICKS;
        if (!canChangeTime(false, activeJob)) return -1L;
        if ("TEAM".equalsIgnoreCase(activeJob)) {
            return saved.rememberPersonalTime() ? saved.teamTimeTicks() : sessionTeamTicks;
        }
        return saved.rememberPersonalTime() ? saved.builderTimeTicks() : sessionBuilderTicks;
    }

    /** Berechnet die effektive Label-Skalierung für {@link Haltanzeige}. */
    public static float computeLabelScale(Data data, double distance) {
        float base = data.goalDistanceScaling() ? (float) Math.max(1.0, distance / 12.0) : 1.5f;
        return base * (data.goalTextSizePercent() / 100.0f);
    }

    public static String formatTicks(long ticks) {
        if (ticks < 0) return "Server Time";
        long adjusted = Math.floorMod(ticks + 6000, 24000);
        int hour = (int) (adjusted / 1000);
        int minute = (int) Math.round((adjusted % 1000) * 60.0 / 1000.0) % 60;
        return String.format(Locale.ROOT, "%02d:%02d", hour, minute);
    }
}
