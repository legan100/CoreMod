package de.niconagel.coremod.block;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WindowLightSimulationTest {

    @Test
    void profilesVaryIntensitiesAndTimesAcrossPositions() {
        Set<Integer> intensities = new HashSet<>();
        Set<Integer> duskTicks = new HashSet<>();
        Set<Integer> nightOffTicks = new HashSet<>();
        int staysLateOrAllNight = 0;

        for (int i = 0; i < 300; i++) {
            WindowLightSimulation.Profile p = WindowLightSimulation.profileFor(
                    i * 31L + 7L,
                    0L,
                    WindowLightSimulation.Config.DEFAULT
            );
            assertTrue(p.baseIntensity() >= WindowLightSimulation.Config.DEFAULT.minLight()
                    && p.baseIntensity() <= WindowLightSimulation.Config.DEFAULT.maxLight());
            intensities.add(p.baseIntensity());
            duskTicks.add(p.duskOnTick());
            nightOffTicks.add(p.nightOffTick());
            if (p.staysOnLate() || p.staysAllNight()) {
                staysLateOrAllNight++;
            }
        }

        assertTrue(intensities.size() >= 6, "Erwartet verschiedene Lichtstärken, gefunden: " + intensities);
        assertTrue(duskTicks.size() > 50, "Erwartet verschiedene Einschaltzeiten");
        assertTrue(nightOffTicks.size() > 50, "Erwartet verschiedene Ausschaltzeiten");
        assertTrue(staysLateOrAllNight > 10 && staysLateOrAllNight < 120,
                "Erwartet gemischte Wahrscheinlichkeit fürs Anbleiben: " + staysLateOrAllNight);
    }

    @Test
    void eveningLightsUpAndNightTurnsMostLightsOff() {
        int litAtNoon = 0;
        int litInEvening = 0;
        int litLateNight = 0;

        for (int i = 0; i < 200; i++) {
            long posSeed = 1000L + i * 97L;
            Random rng = new Random(i);

            WindowLightSimulation.State dayState = new WindowLightSimulation.State();
            if (WindowLightSimulation.tick(dayState, posSeed, 6000L, 100L, WindowLightSimulation.Config.DEFAULT, rng) > 0) {
                litAtNoon++;
            }

            WindowLightSimulation.State eveningState = new WindowLightSimulation.State();
            if (WindowLightSimulation.tick(eveningState, posSeed, 14500L, 100L, WindowLightSimulation.Config.DEFAULT, rng) > 0) {
                litInEvening++;
            }

            WindowLightSimulation.State nightState = new WindowLightSimulation.State();
            if (WindowLightSimulation.tick(nightState, posSeed, 20000L, 100L, WindowLightSimulation.Config.DEFAULT, rng) > 0) {
                litLateNight++;
            }
        }

        assertEquals(0, litAtNoon);
        assertTrue(litInEvening > 130, "Abends sollten die meisten Fenster an sein: " + litInEvening);
        assertTrue(litLateNight < litInEvening / 3, "Nachts sollten die meisten Fenster ausgehen: " + litLateNight);
        assertTrue(litLateNight > 0, "Einzelne Fenster sollten nachts anbleiben können");
    }

    @Test
    void nightOffChanceControlsWhetherLightsTurnOffAtNight() {
        WindowLightSimulation.Config alwaysOffNight = new WindowLightSimulation.Config(5, 12, 100, 100, 0, 0);
        WindowLightSimulation.Config neverOffNight = new WindowLightSimulation.Config(5, 12, 0, 100, 0, 0);

        int litWhenNightOffIs100 = 0;
        int litWhenNightOffIs0 = 0;

        for (int i = 0; i < 100; i++) {
            long posSeed = 2000L + i * 53L;
            Random rng = new Random(i);

            WindowLightSimulation.State stateOff = new WindowLightSimulation.State();
            if (WindowLightSimulation.tick(stateOff, posSeed, 20000L, 100L, alwaysOffNight, rng) > 0) {
                litWhenNightOffIs100++;
            }

            WindowLightSimulation.State stateOn = new WindowLightSimulation.State();
            if (WindowLightSimulation.tick(stateOn, posSeed, 20000L, 100L, neverOffNight, rng) > 0) {
                litWhenNightOffIs0++;
            }
        }

        assertEquals(0, litWhenNightOffIs100);
        assertEquals(100, litWhenNightOffIs0);
    }

    @Test
    void transitionsAcrossEveningAndNightUpdateGraduallyWithDelay() {
        WindowLightSimulation.Config config = new WindowLightSimulation.Config(4, 10, 100, 100, 0, 15);

        long chosenSeed = -1;
        WindowLightSimulation.Profile chosenProfile = null;
        for (int i = 0; i < 200; i++) {
            long seed = 5000L + i;
            WindowLightSimulation.Profile p = WindowLightSimulation.profileFor(seed, 0L, config);
            if (p.eveningActive() && !p.staysOnLate() && !p.staysAllNight()) {
                chosenSeed = seed;
                chosenProfile = p;
                break;
            }
        }
        assertTrue(chosenSeed != -1);

        WindowLightSimulation.State state = new WindowLightSimulation.State();
        Random rng = new Random(42L);

        // Start am Tag (12:00 = 6000) -> aus
        int levelDay = WindowLightSimulation.tick(state, chosenSeed, 6000L, 0L, config, rng);
        assertEquals(0, levelDay);
        assertFalse(state.lit);

        // Normales Voranschreiten bis nach duskOnTick + maximaler Delay (15s = 300 Ticks) -> geht an
        long gameTime = 0L;
        boolean sawPending = false;
        long dayTime = 6050L;
        while (dayTime <= chosenProfile.duskOnTick() + 100L) {
            gameTime += 200L;
            WindowLightSimulation.tick(state, chosenSeed, dayTime, gameTime, config, rng);
            if (state.hasPending && state.pendingLit) {
                sawPending = true;
            }
            dayTime += 50L;
        }
        // Delay sicher abwarten ohne Zeitsprung
        for (int step = 0; step < 3; step++) {
            gameTime += 200L;
            WindowLightSimulation.tick(state, chosenSeed, dayTime, gameTime, config, rng);
        }

        assertTrue(sawPending || state.lit, "Verzögerter Einschaltübergang sollte geplant oder aktiv sein");
        assertTrue(state.lit, "Fenster sollte nach duskOnTick + Delay angegangen sein");
        assertTrue(state.intensity >= 4 && state.intensity <= 10);

        // Weiter bis nach nightOffTick + Delay -> geht automatisch wieder aus
        while (dayTime <= chosenProfile.nightOffTick() + 100L) {
            gameTime += 200L;
            dayTime += 50L;
            WindowLightSimulation.tick(state, chosenSeed, dayTime, gameTime, config, rng);
        }
        for (int step = 0; step < 3; step++) {
            gameTime += 200L;
            WindowLightSimulation.tick(state, chosenSeed, dayTime, gameTime, config, rng);
        }

        assertFalse(state.lit, "Fenster sollte nach nightOffTick + Delay automatisch ausgegangen sein");
    }

    @Test
    void configClampsAndRoundTripsThroughNbtAndLightRange() {
        WindowLightSimulation.Config raw = new WindowLightSimulation.Config(14, 9, 150, -5, 42, 999);
        WindowLightSimulation.Config clamped = raw.clamped();
        assertEquals(new WindowLightSimulation.Config(9, 9, 100, 0, 42, 300), clamped);

        CompoundTag tag = new CompoundTag();
        raw.writeToTag(tag);
        WindowLightSimulation.Config loaded = WindowLightSimulation.Config.readFromTag(tag);
        assertEquals(clamped, loaded);

        WindowLightSimulation.State state = new WindowLightSimulation.State();
        WindowLightSimulation.Config fixedSeven = new WindowLightSimulation.Config(7, 7, 100, 100, 0, 0);
        Random rng = new Random(1L);

        int evening = WindowLightSimulation.tick(state, 123L, 14500L, 100L, fixedSeven, rng);
        assertEquals(7, evening);

        int noon = WindowLightSimulation.tick(state, 123L, 6000L, 200L, fixedSeven, rng);
        assertEquals(0, noon);
    }
}
