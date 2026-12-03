package de.niconagel.coremod.environment;

import de.niconagel.coremod.client.environment.ClientRealSolarModel;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RealSolarModelTest {

    @Test
    void capturesWinterVsSummerSolarElevationAtOrigin() {
        double lat = GeoProjection.ORIGIN_LAT;
        double lon = GeoProjection.ORIGIN_LON;

        // Summer solstice solar noon (~11:18 UTC at 10.99°E)
        RealSolarModel.SolarState summerNoon = RealSolarModel.compute(Instant.parse("2026-06-21T11:18:00Z"), lat, lon);
        assertTrue(summerNoon.elevationDeg() > 62.5 && summerNoon.elevationDeg() < 65.0,
                "Expected ~64° summer noon elevation, got " + summerNoon.elevationDeg());
        assertEquals(180.0, summerNoon.azimuthDeg(), 5.0);

        // Winter solstice solar noon (~11:15 UTC at 10.99°E)
        RealSolarModel.SolarState winterNoon = RealSolarModel.compute(Instant.parse("2026-12-21T11:15:00Z"), lat, lon);
        assertTrue(winterNoon.elevationDeg() > 16.0 && winterNoon.elevationDeg() < 18.5,
                "Expected ~17.1° winter noon elevation, got " + winterNoon.elevationDeg());
        assertEquals(180.0, winterNoon.azimuthDeg(), 5.0);
    }

    @Test
    void decemberLateAfternoonAt1736LocalIsAlreadyDarkNauticalTwilight() {
        // 2026-12-02 17:36:51+01:00 = 16:36:51Z -> well after ~16:22 CET sunset in Fürth
        Instant instant = Instant.parse("2026-12-02T16:36:51Z");
        RealSolarModel.SolarState solar = RealSolarModel.compute(instant, GeoProjection.ORIGIN_LAT, GeoProjection.ORIGIN_LON);
        assertTrue(solar.elevationDeg() < -10.0, "Expected sun well below -10°, got " + solar.elevationDeg());

        ClientRealSolarModel.SolarState clientSolar = ClientRealSolarModel.compute(
                instant, GeoProjection.ORIGIN_LAT, GeoProjection.ORIGIN_LON);
        float skyDarken = ClientRealSolarModel.computeSkyDarken(clientSolar, 0.0f, 0.0f, 0.0f);
        assertTrue(skyDarken < 0.02f, "Expected genuinely dark sky after 17:36 in Dec, got " + skyDarken);
    }

    @Test
    void longitudeChangesSolarTimeContinuously() {
        Instant duskBerlin = Instant.parse("2026-03-20T17:15:00Z");
        GeoProjection.LatLon west = GeoProjection.toLatLon(-500_000.0, 0.0); // ~500 km west
        GeoProjection.LatLon east = GeoProjection.toLatLon(500_000.0, 0.0);  // ~500 km east

        RealSolarModel.SolarState westSolar = RealSolarModel.compute(duskBerlin, west.lat(), west.lon());
        RealSolarModel.SolarState eastSolar = RealSolarModel.compute(duskBerlin, east.lat(), east.lon());
        assertTrue(westSolar.elevationDeg() > eastSolar.elevationDeg() + 5.0,
                "Western coordinate should still have higher sun at dusk than eastern coordinate");
    }

    @Test
    void fullNightIsMuchDarkerAndTightensVisibilityFog() {
        ClientRealSolarModel.SolarState midnight = ClientRealSolarModel.compute(
                Instant.parse("2026-12-02T23:00:00Z"), GeoProjection.ORIGIN_LAT, GeoProjection.ORIGIN_LON);
        float clearMidnightDarken = ClientRealSolarModel.computeSkyDarken(midnight, 0.0f, 0.0f, 0.0f);
        assertTrue(clearMidnightDarken < 0.025f, "Midnight skyDarken should be < 0.025, got " + clearMidnightDarken);

        float[] planes = ClientRealSolarModel.computeFogPlanes(192.0f, 256.0f, clearMidnightDarken, 0.5f, 0.0f, 0.0f, 0.2);
        assertTrue(planes[1] < 90.0f, "Full night fog end should sharply limit far visibility, got " + planes[1]);
    }

    @Test
    void equivalentDayTimeIsContinuousAtHorizon() {
        long sunAtHorizon = RealSolarModel.equivalentTicksOfDay(
                new RealSolarModel.SolarState(0.01, 240.0, -22.0, 60.0, 0.5, 1.0, -10.0));
        long sunJustBelow = RealSolarModel.equivalentTicksOfDay(
                new RealSolarModel.SolarState(-0.01, 240.0, -22.0, 60.0, 0.5, 1.0, -10.0));
        assertTrue(Math.abs(sunAtHorizon - sunJustBelow) <= 10,
                "Expected continuous tick transition across sunset horizon: " + sunAtHorizon + " vs " + sunJustBelow);
    }
}
