package de.niconagel.coremod.block;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Simuliert realistische Hausbeleuchtung für {@link WindowLightBlock}:
 * konfigurierbare Lichtstärke (Min/Max), Ausschalt-Wahrscheinlichkeit in der Nacht,
 * Einschalt-Wahrscheinlichkeit am Abend, Aktivitäts-Chance und Schalt-Verzögerung.
 */
public final class WindowLightSimulation {

    public static final long DAY_TICKS = 24_000L;
    public static final long TIME_JUMP_THRESHOLD = 120L;
    public static final int MAX_CONNECTED_WINDOW_SIZE = 256;

    public static final List<Preset> DEFAULT_PRESETS = List.of(
            new Preset("coremod.window_light.preset.standard", new Config(6, 15, 85, 85, 10, 30)),
            new Preset("coremod.window_light.preset.cozy", new Config(3, 8, 90, 75, 5, 45)),
            new Preset("coremod.window_light.preset.office", new Config(11, 15, 95, 95, 5, 20)),
            new Preset("coremod.window_light.preset.all_night", new Config(8, 13, 0, 100, 0, 10)),
            new Preset("coremod.window_light.preset.lively", new Config(5, 14, 70, 90, 40, 15))
    );

    private static final int[][] CONNECTED_OFFSETS = buildConnectedOffsets();

    private WindowLightSimulation() {
    }

    private static int[][] buildConnectedOffsets() {
        List<int[]> offsets = new ArrayList<>(18);
        for (Direction dir : Direction.values()) {
            offsets.add(new int[]{dir.getStepX(), dir.getStepY(), dir.getStepZ()});
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) == 2) {
                        offsets.add(new int[]{dx, dy, dz});
                    }
                }
            }
        }
        return offsets.toArray(int[][]::new);
    }

    public record Preset(String translationKey, Config config) {
    }

    public enum Phase {
        DAY,
        EVENING,
        LATE_NIGHT,
        DAWN
    }

    public record Config(
            int minLight,
            int maxLight,
            int nightOffChance,
            int eveningOnChance,
            int toggleChance,
            int delaySeconds
    ) {
        public static final Config DEFAULT = new Config(6, 15, 85, 85, 10, 30);

        public Config clamped() {
            int clampedMax = Math.clamp(maxLight, 1, 15);
            int clampedMin = Math.clamp(minLight, 1, clampedMax);
            return new Config(
                    clampedMin,
                    clampedMax,
                    Math.clamp(nightOffChance, 0, 100),
                    Math.clamp(eveningOnChance, 0, 100),
                    Math.clamp(toggleChance, 0, 100),
                    Math.clamp(delaySeconds, 0, 300)
            );
        }

        public void writeToTag(CompoundTag tag) {
            Config c = clamped();
            tag.putInt("MinLight", c.minLight);
            tag.putInt("MaxLight", c.maxLight);
            tag.putInt("NightOffChance", c.nightOffChance);
            tag.putInt("EveningOnChance", c.eveningOnChance);
            tag.putInt("ToggleChance", c.toggleChance);
            tag.putInt("DelaySeconds", c.delaySeconds);
        }

        public static boolean hasConfigTag(CompoundTag tag) {
            return tag != null && tag.contains("MaxLight");
        }

        public static Config readFromTag(CompoundTag tag) {
            if (!hasConfigTag(tag)) {
                return DEFAULT;
            }
            return new Config(
                    tag.contains("MinLight") ? tag.getInt("MinLight") : DEFAULT.minLight,
                    tag.getInt("MaxLight"),
                    tag.contains("NightOffChance") ? tag.getInt("NightOffChance") : DEFAULT.nightOffChance,
                    tag.contains("EveningOnChance") ? tag.getInt("EveningOnChance") : DEFAULT.eveningOnChance,
                    tag.contains("ToggleChance") ? tag.getInt("ToggleChance") : DEFAULT.toggleChance,
                    tag.contains("DelaySeconds") ? tag.getInt("DelaySeconds") : DEFAULT.delaySeconds
            ).clamped();
        }
    }

    public record Profile(
            int baseIntensity,
            int duskOnTick,
            boolean eveningActive,
            int nightOffTick,
            boolean staysOnLate,
            int lateOffTick,
            boolean staysAllNight,
            boolean dawnActive,
            int dawnOnTick,
            int morningOffTick
    ) {
    }

    public static final class State {
        public boolean initialized;
        public boolean lit;
        public int intensity;
        public long lastDayTime;
        public long nextCheckGameTime;
        public long holdUntilGameTime;
        public boolean hasPending;
        public boolean pendingLit;
        public long pendingAtGameTime;

        public void copyFrom(State other) {
            this.initialized = other.initialized;
            this.lit = other.lit;
            this.intensity = other.intensity;
            this.lastDayTime = other.lastDayTime;
            this.nextCheckGameTime = other.nextCheckGameTime;
            this.holdUntilGameTime = other.holdUntilGameTime;
            this.hasPending = other.hasPending;
            this.pendingLit = other.pendingLit;
            this.pendingAtGameTime = other.pendingAtGameTime;
        }
    }

    public static void appendTooltip(ItemStack stack, List<Component> tooltip) {
        tooltip.add(Component.translatable("block.coremod.window_light.desc1").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("block.coremod.window_light.desc2").withStyle(ChatFormatting.DARK_GRAY));
        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        if (customData != null) {
            CompoundTag tag = customData.copyTag();
            if (Config.hasConfigTag(tag)) {
                Config c = Config.readFromTag(tag);
                tooltip.add(Component.literal(formatSummary(c)).withStyle(ChatFormatting.GOLD));
            }
        }
    }

    public static String formatSummary(Config c) {
        return "Light: " + c.minLight() + "-" + c.maxLight()
                + " | Night Off: " + c.nightOffChance() + "%"
                + " | Evening On: " + c.eveningOnChance() + "%"
                + " | Delay: " + c.delaySeconds() + "s";
    }

    /**
     * Findet alle über Blockflächen oder eine Blockkante (diagonal) verbundenen Fensterlicht-Blöcke einer Fenstergruppe,
     * sortiert nach {@link BlockPos#compareTo}, sodass {@code getFirst()} den einheitlichen Gruppenleiter bildet.
     */
    public static List<BlockPos> findConnectedWindow(BlockPos origin, Predicate<BlockPos> isWindowLight) {
        if (!isWindowLight.test(origin)) {
            return List.of();
        }
        List<BlockPos> result = new ArrayList<>();
        Set<BlockPos> visited = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        visited.add(origin);
        queue.add(origin);
        while (!queue.isEmpty() && visited.size() < MAX_CONNECTED_WINDOW_SIZE) {
            BlockPos current = queue.poll();
            result.add(current);
            for (int[] offset : CONNECTED_OFFSETS) {
                BlockPos next = current.offset(offset[0], offset[1], offset[2]);
                if (!visited.contains(next) && isWindowLight.test(next)) {
                    visited.add(next);
                    queue.add(next);
                    if (visited.size() >= MAX_CONNECTED_WINDOW_SIZE) {
                        break;
                    }
                }
            }
        }
        while (!queue.isEmpty()) {
            result.add(queue.poll());
        }
        result.sort(Comparator.naturalOrder());
        return result;
    }

    /** Erzeugt ein deterministisches Tagesprofil für Blockposition, Tag und Konfiguration. */
    public static Profile profileFor(long posSeed, long dayIndex, Config config) {
        Config c = config.clamped();
        long roomHash = mix64(posSeed ^ 0x517CC1B727220A95L);
        int span = c.maxLight() - c.minLight() + 1;
        int baseIntensity = c.minLight() + (int) Math.floorMod(roomHash >>> 8, span);

        Random dayRng = new Random(mix64(posSeed ^ mix64(dayIndex * 0x9E3779B97F4A7C15L)));
        int duskOnTick = 11300 + dayRng.nextInt(2201); // ~17:18 - 19:30
        boolean eveningActive = dayRng.nextDouble() < (c.eveningOnChance() / 100.0);
        // Dreiecksverteilung um ~23:00 (17000) zwischen ~21:24 und ~01:12
        int nightOffTick = 15400 + (dayRng.nextInt(1901) + dayRng.nextInt(1901));

        boolean staysAllNight;
        boolean staysOnLate;
        if (c.nightOffChance() == 0) {
            staysAllNight = true;
            staysOnLate = false;
        } else if (c.nightOffChance() == 100) {
            staysAllNight = false;
            staysOnLate = false;
        } else {
            boolean staysOn = dayRng.nextDouble() >= (c.nightOffChance() / 100.0);
            staysAllNight = staysOn && dayRng.nextDouble() < 0.35;
            staysOnLate = staysOn && !staysAllNight;
        }

        int lateOffTick = 19200 + dayRng.nextInt(2801); // ~01:12 - 04:00
        boolean dawnActive = c.eveningOnChance() > 0 && dayRng.nextDouble() < (0.30 * c.eveningOnChance() / 100.0);
        int dawnOnTick = 22200 + dayRng.nextInt(1401); // ~04:12 - 05:36
        int morningOffTick = 200 + dayRng.nextInt(1001); // ~06:12 - 07:12

        return new Profile(
                baseIntensity,
                duskOnTick,
                eveningActive,
                nightOffTick,
                staysOnLate,
                lateOffTick,
                staysAllNight,
                dawnActive,
                dawnOnTick,
                morningOffTick
        );
    }

    public static Phase phaseAt(Profile profile, long timeOfDay) {
        if (timeOfDay >= profile.morningOffTick() && timeOfDay < profile.duskOnTick()) {
            return Phase.DAY;
        }
        if (timeOfDay >= profile.duskOnTick() && timeOfDay < profile.nightOffTick()) {
            return Phase.EVENING;
        }
        if (timeOfDay >= profile.nightOffTick() && timeOfDay < profile.dawnOnTick()) {
            return Phase.LATE_NIGHT;
        }
        return Phase.DAWN;
    }

    /** Normaler Sollzustand für eine Uhrzeit (ohne kurzzeitige Zufallsschwankungen). */
    public static boolean shouldNormallyBeLit(Profile profile, long timeOfDay) {
        return switch (phaseAt(profile, timeOfDay)) {
            case DAY -> false;
            case EVENING -> profile.eveningActive();
            case LATE_NIGHT -> profile.staysAllNight()
                    || (profile.staysOnLate() && timeOfDay < profile.lateOffTick());
            case DAWN -> profile.dawnActive() || profile.staysAllNight();
        };
    }

    /** Aktualisiert {@code state} bei Bedarf und liefert das resultierende Lichtlevel (0 = aus, 1..15 = an). */
    public static int tick(State state, long posSeed, long dayTime, long gameTime, Config config, Random rng) {
        Config c = config.clamped();
        long timeOfDay = Math.floorMod(dayTime, DAY_TICKS);
        long dayIndex = Math.floorDiv(dayTime, DAY_TICKS);
        Profile profile = profileFor(posSeed, dayIndex, c);
        long delayTicks = c.delaySeconds() * 20L;
        long checkStep = Math.clamp(Math.max(40L, delayTicks / 2L), 40L, 400L);
        long holdDuration = Math.max(200L, delayTicks);

        boolean timeJumped = !state.initialized || Math.abs(dayTime - state.lastDayTime) > TIME_JUMP_THRESHOLD;
        if (timeJumped) {
            state.hasPending = false;
            state.lit = shouldNormallyBeLit(profile, timeOfDay);
            state.intensity = state.lit ? resolveIntensity(profile, c, rng) : 0;
            state.holdUntilGameTime = gameTime + holdDuration;
            state.lastDayTime = dayTime;
            state.nextCheckGameTime = gameTime + checkStep + rng.nextInt((int) (checkStep / 2 + 1));
            state.initialized = true;
            return state.lit ? state.intensity : 0;
        }

        if (state.hasPending && gameTime >= state.pendingAtGameTime) {
            state.hasPending = false;
            if (state.pendingLit) {
                turnOn(state, profile, c, gameTime + holdDuration, rng);
            } else {
                turnOff(state, gameTime + holdDuration);
            }
        }

        if (gameTime < state.nextCheckGameTime) {
            if (state.lit) {
                state.intensity = Math.clamp(state.intensity, c.minLight(), c.maxLight());
            }
            return state.lit ? state.intensity : 0;
        }

        long prevTimeOfDay = Math.floorMod(state.lastDayTime, DAY_TICKS);
        Phase phase = phaseAt(profile, timeOfDay);
        boolean transitioned = applyBoundaryTransitions(state, profile, c, prevTimeOfDay, timeOfDay, gameTime, delayTicks, holdDuration, rng);

        if (!transitioned && !state.hasPending && gameTime >= state.holdUntilGameTime) {
            applyFluctuations(state, profile, c, phase, timeOfDay, gameTime, holdDuration, rng);
        }

        if (state.lit) {
            state.intensity = Math.clamp(state.intensity, c.minLight(), c.maxLight());
        }

        state.lastDayTime = dayTime;
        state.nextCheckGameTime = gameTime + checkStep + rng.nextInt((int) (checkStep / 2 + 1));
        return state.lit ? state.intensity : 0;
    }

    private static boolean applyBoundaryTransitions(State state, Profile profile, Config c, long prevTimeOfDay,
                                                    long timeOfDay, long gameTime, long delayTicks, long holdDuration, Random rng) {
        if (crossed(prevTimeOfDay, timeOfDay, profile.duskOnTick())) {
            if (profile.eveningActive() && !state.lit) {
                scheduleOrApply(state, profile, c, true, gameTime, delayTicks, holdDuration, rng);
                return true;
            }
        }
        if (crossed(prevTimeOfDay, timeOfDay, profile.nightOffTick())) {
            if (!profile.staysOnLate() && !profile.staysAllNight() && state.lit) {
                scheduleOrApply(state, profile, c, false, gameTime, delayTicks, holdDuration, rng);
                return true;
            }
        }
        if (crossed(prevTimeOfDay, timeOfDay, profile.lateOffTick())) {
            if (profile.staysOnLate() && !profile.staysAllNight() && state.lit) {
                scheduleOrApply(state, profile, c, false, gameTime, delayTicks, holdDuration, rng);
                return true;
            }
        }
        if (crossed(prevTimeOfDay, timeOfDay, profile.dawnOnTick())) {
            if (profile.dawnActive() && !state.lit) {
                scheduleOrApply(state, profile, c, true, gameTime, delayTicks, holdDuration, rng);
                return true;
            }
        }
        if (crossed(prevTimeOfDay, timeOfDay, profile.morningOffTick())) {
            if (state.lit) {
                scheduleOrApply(state, profile, c, false, gameTime, delayTicks, holdDuration, rng);
                return true;
            }
        }
        return false;
    }

    private static void scheduleOrApply(State state, Profile profile, Config c, boolean targetLit,
                                        long gameTime, long delayTicks, long holdDuration, Random rng) {
        if (delayTicks <= 0) {
            state.hasPending = false;
            if (targetLit) {
                turnOn(state, profile, c, gameTime + holdDuration, rng);
            } else {
                turnOff(state, gameTime + holdDuration);
            }
            return;
        }
        long offset = rng.nextLong(delayTicks + 1);
        state.hasPending = true;
        state.pendingLit = targetLit;
        state.pendingAtGameTime = gameTime + offset;
    }

    private static void applyFluctuations(State state, Profile profile, Config c, Phase phase, long timeOfDay,
                                          long gameTime, long holdDuration, Random rng) {
        double activityScale = c.toggleChance() / 100.0;
        switch (phase) {
            case DAY -> {
                if (state.lit) {
                    turnOff(state, gameTime + holdDuration);
                } else if (activityScale > 0 && rng.nextDouble() < 0.01 * activityScale) {
                    turnOn(state, profile, c, gameTime + holdDuration + rng.nextInt(1200), rng);
                }
            }
            case EVENING -> {
                if (state.lit) {
                    double offChance = (profile.eveningActive() ? 0.15 : 0.40) * activityScale;
                    if (activityScale > 0 && rng.nextDouble() < offChance) {
                        turnOff(state, gameTime + holdDuration + rng.nextInt(2400));
                    } else if (c.minLight() < c.maxLight() && activityScale > 0 && rng.nextDouble() < 0.15 * activityScale) {
                        state.intensity = resolveIntensity(profile, c, rng);
                        state.holdUntilGameTime = gameTime + holdDuration;
                    }
                } else {
                    double onChance = (profile.eveningActive() ? 0.35 : 0.10) * activityScale;
                    if (activityScale > 0 && rng.nextDouble() < onChance) {
                        turnOn(state, profile, c, gameTime + holdDuration + rng.nextInt(2400), rng);
                    }
                }
            }
            case LATE_NIGHT -> {
                boolean allowedBySchedule = profile.staysAllNight()
                        || (profile.staysOnLate() && timeOfDay < profile.lateOffTick());
                if (state.lit) {
                    if (!allowedBySchedule) {
                        turnOff(state, gameTime + holdDuration);
                    } else if (!profile.staysAllNight() && activityScale > 0 && rng.nextDouble() < 0.20 * activityScale) {
                        turnOff(state, gameTime + holdDuration);
                    }
                } else if (activityScale > 0 && rng.nextDouble() < 0.12 * activityScale) {
                    turnOn(state, profile, c, gameTime + holdDuration + rng.nextInt(1800), rng);
                }
            }
            case DAWN -> {
                if (!state.lit && profile.dawnActive() && activityScale > 0 && rng.nextDouble() < 0.25 * activityScale) {
                    turnOn(state, profile, c, gameTime + holdDuration, rng);
                } else if (state.lit && !profile.dawnActive() && !profile.staysAllNight()) {
                    turnOff(state, gameTime + holdDuration);
                }
            }
        }
    }

    private static void turnOn(State state, Profile profile, Config c, long holdUntil, Random rng) {
        state.lit = true;
        state.intensity = resolveIntensity(profile, c, rng);
        state.holdUntilGameTime = holdUntil;
    }

    private static void turnOff(State state, long holdUntil) {
        state.lit = false;
        state.intensity = 0;
        state.holdUntilGameTime = holdUntil;
    }

    private static int resolveIntensity(Profile profile, Config c, Random rng) {
        if (c.minLight() >= c.maxLight()) {
            return c.maxLight();
        }
        int delta = rng.nextInt(3) - 1;
        return Math.clamp(profile.baseIntensity() + delta, c.minLight(), c.maxLight());
    }

    static boolean crossed(long prevTimeOfDay, long timeOfDay, int targetTick) {
        if (prevTimeOfDay == timeOfDay) {
            return false;
        }
        if (prevTimeOfDay < timeOfDay) {
            return prevTimeOfDay < targetTick && targetTick <= timeOfDay;
        }
        return prevTimeOfDay < targetTick || targetTick <= timeOfDay;
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
