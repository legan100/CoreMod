package de.niconagel.coremod.client;

import de.niconagel.coremod.client.GameplaySettings.Data;
import de.niconagel.coremod.client.GameplaySettings.GoalColor;
import de.niconagel.coremod.client.GameplaySettings.GoalStops;
import de.niconagel.coremod.client.GameplaySettings.GoalStyle;
import de.niconagel.coremod.client.GameplaySettings.TimePreset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class GameplaySettingsTest {

    @TempDir
    Path tempDir;

    @Test
    void defaultsAndRoundTripPersistAllFields() {
        Path file = tempDir.resolve("gameplay.json");
        Data defaults = GameplaySettings.loadFrom(file);
        assertEquals(Data.defaults(), defaults);
        assertEquals(GoalStops.ALL.id(), defaults.stopGuides());

        Data custom = new Data(
                GoalStops.FIRST_ONLY.id(),
                GoalStyle.POINT.id(),
                GoalColor.CYAN.id(),
                false,
                false,
                150,
                false,
                6,
                96,
                true,
                false,
                false,
                false,
                false,
                6000L,
                14000L
        );
        GameplaySettings.saveTo(file, custom);
        assertEquals(custom, GameplaySettings.loadFrom(file));
    }

    @Test
    void partialJsonKeepsTrueDefaultsForMissingKeysAndSanitizesBounds() throws Exception {
        Path file = tempDir.resolve("partial.json");
        Files.writeString(file, """
                {
                  "stopGuides": "unknown",
                  "goalStyle": "invalid_style",
                  "goalTextSizePercent": 999,
                  "goalLabelHeight": -3,
                  "beaconBeamHeight": 500,
                  "nextStopHud": true
                }
                """, StandardCharsets.UTF_8);

        Data loaded = GameplaySettings.loadFrom(file);
        assertEquals(GoalStops.ALL.id(), loaded.stopGuides());
        assertEquals(GoalStyle.BEACON.id(), loaded.goalStyle());
        assertEquals(GoalColor.YELLOW.id(), loaded.goalColor());
        assertTrue(loaded.showGoalText());
        assertTrue(loaded.showGoalDistance());
        assertTrue(loaded.goalDistanceScaling());
        assertTrue(loaded.fadeTransitions());
        assertTrue(loaded.showEditorLabels());
        assertTrue(loaded.showSignalboxGrid());
        assertTrue(loaded.rememberPersonalTime());
        assertTrue(loaded.nextStopHud());
        assertEquals(GameplaySettings.MAX_TEXT_SIZE, loaded.goalTextSizePercent());
        assertEquals(GameplaySettings.MIN_LABEL_HEIGHT, loaded.goalLabelHeight());
        assertEquals(GameplaySettings.MAX_BEAM_HEIGHT, loaded.beaconBeamHeight());
    }

    @Test
    void goalStyleVisibilityAndLabelScaleBehaveAsExpected() {
        assertTrue(GoalStyle.BEACON.showsBeam());
        assertFalse(GoalStyle.BEACON.showsPoint());
        assertTrue(GoalStyle.BEACON.showsText(true));
        assertFalse(GoalStyle.BEACON.showsText(false));

        assertFalse(GoalStyle.POINT.showsBeam());
        assertTrue(GoalStyle.POINT.showsPoint());
        assertTrue(GoalStyle.POINT.showsText(true));
        assertFalse(GoalStyle.POINT.showsText(false));

        assertFalse(GoalStyle.TEXT_ONLY.showsBeam());
        assertFalse(GoalStyle.TEXT_ONLY.showsPoint());
        assertTrue(GoalStyle.TEXT_ONLY.showsText(false));

        assertFalse(GoalStyle.NONE.showsBeam());
        assertFalse(GoalStyle.NONE.showsPoint());
        assertFalse(GoalStyle.NONE.showsText(true));

        Data fixedSmall = new Data("first", "text", "yellow", true, true, 50, false, 4, 64, false, true, true, true, true, -1, -1);
        assertEquals(0.75f, GameplaySettings.computeLabelScale(fixedSmall, 120.0), 1e-4f);

        Data dynamicLarge = new Data("all", "beacon", "yellow", true, true, 200, true, 4, 64, false, true, true, true, true, -1, -1);
        assertEquals(10.0f, GameplaySettings.computeLabelScale(dynamicLarge, 60.0), 1e-4f);
    }

    @Test
    void roleTimeRulesEnforceMenuNoonLockedRolesAndPerRoleCustomTimes() {
        Data saved = new Data("first", "beacon", "yellow", true, true, 100, true, 4, 64, false, true, true, true, true, 6000L, -1L);

        // Main menu is always 12:00 (6000 ticks) and cannot be changed
        assertFalse(GameplaySettings.canChangeTime(true, null));
        assertFalse(GameplaySettings.canChangeTime(true, "BUILDER"));
        assertEquals(6000L, GameplaySettings.resolveWorldTime(true, "BUILDER", saved, 1000L, 2000L));
        assertEquals(6000L, GameplaySettings.resolveWorldTime(true, null, saved, -1L, -1L));

        // TF, FDL, and Guest (Zuschauer) cannot change time and always get Server Time (-1)
        for (String locked : new String[]{"TF", "FDL", "ZUSCHAUER"}) {
            assertFalse(GameplaySettings.canChangeTime(false, locked));
            assertEquals(-1L, GameplaySettings.resolveWorldTime(false, locked, saved, 12000L, 12000L));
        }

        // Builder keeps custom builderTimeTicks (12:00) while Team keeps Server Time (-1)
        assertTrue(GameplaySettings.canChangeTime(false, "BUILDER"));
        assertTrue(GameplaySettings.canChangeTime(false, "TEAM"));
        assertEquals(6000L, GameplaySettings.resolveWorldTime(false, "BUILDER", saved, -1L, -1L));
        assertEquals(-1L, GameplaySettings.resolveWorldTime(false, "TEAM", saved, 6000L, -1L));

        // When rememberPersonalTime is disabled, session values are used per role
        Data transientOnly = new Data("first", "beacon", "yellow", true, true, 100, true, 4, 64, false, true, true, true, false, 6000L, 11000L);
        assertEquals(3000L, GameplaySettings.resolveWorldTime(false, "BUILDER", transientOnly, 3000L, 9000L));
        assertEquals(9000L, GameplaySettings.resolveWorldTime(false, "TEAM", transientOnly, 3000L, 9000L));

        assertEquals("Server Time", GameplaySettings.formatTicks(-1));
        assertEquals("12:00", GameplaySettings.formatTicks(6000));
        assertEquals(TimePreset.NOON, TimePreset.nearest(6050));
        assertEquals(TimePreset.SERVER, TimePreset.nearest(-1));
    }
}
