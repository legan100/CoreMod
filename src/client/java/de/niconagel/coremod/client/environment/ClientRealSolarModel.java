package de.niconagel.coremod.client.environment;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.time.Instant;

/**
 * Client-side astronomical solar/lunar calculation and physically-motivated lighting, sky,
 * twilight, night-darkness, and visibility curves.
 */
public final class ClientRealSolarModel {

    private static final double J2000_JD = 2451545.0;
    private static final double UNIX_EPOCH_JD = 2440587.5;
    private static final double NEW_MOON_EPOCH_JD = 2451550.09766;
    private static final double SYNODIC_MONTH_DAYS = 29.530588853;

    private ClientRealSolarModel() {
    }

    public record SolarState(
            double elevationDeg,
            double azimuthDeg,
            double declinationDeg,
            double hourAngleDeg,
            double lunarPhase,
            double lunarIllumination,
            double lunarElevationDeg
    ) {
    }

    public static SolarState compute(Instant instant, double latDeg, double lonDeg) {
        double unixSeconds = instant.getEpochSecond() + instant.getNano() * 1e-9;
        double jd = unixSeconds / 86400.0 + UNIX_EPOCH_JD;
        double jc = (jd - J2000_JD) / 36525.0;

        double geomMeanLongSunDeg = mod360(280.46646 + jc * (36000.76983 + jc * 0.0003032));
        double geomMeanAnomSunDeg = 357.52911 + jc * (35999.05029 - 0.0001537 * jc);
        double geomMeanAnomRad = Math.toRadians(geomMeanAnomSunDeg);
        double eccentEarthOrbit = 0.016708634 - jc * (0.000042037 + 0.0000001267 * jc);

        double sunEqOfCtr = Math.sin(geomMeanAnomRad) * (1.914602 - jc * (0.004817 + 0.000014 * jc))
                + Math.sin(2.0 * geomMeanAnomRad) * (0.019993 - 0.000101 * jc)
                + Math.sin(3.0 * geomMeanAnomRad) * 0.000289;

        double sunTrueLongDeg = geomMeanLongSunDeg + sunEqOfCtr;
        double omegaRad = Math.toRadians(125.04 - 1934.136 * jc);
        double sunAppLongRad = Math.toRadians(sunTrueLongDeg - 0.00569 - 0.00478 * Math.sin(omegaRad));

        double meanObliqArcsec = 21.448 - jc * (46.815 + jc * (0.00059 - jc * 0.001813));
        double meanObliqDeg = 23.0 + (26.0 + meanObliqArcsec / 60.0) / 60.0;
        double obliqCorrRad = Math.toRadians(meanObliqDeg + 0.00256 * Math.cos(omegaRad));

        double declinRad = Math.asin(Math.clamp(Math.sin(obliqCorrRad) * Math.sin(sunAppLongRad), -1.0, 1.0));
        double halfObliqTan = Math.tan(obliqCorrRad / 2.0);
        double varY = halfObliqTan * halfObliqTan;
        double l0Rad = Math.toRadians(geomMeanLongSunDeg);

        double eqOfTimeMin = 4.0 * Math.toDegrees(
                varY * Math.sin(2.0 * l0Rad)
                        - 2.0 * eccentEarthOrbit * Math.sin(geomMeanAnomRad)
                        + 4.0 * eccentEarthOrbit * varY * Math.sin(geomMeanAnomRad) * Math.cos(2.0 * l0Rad)
                        - 0.5 * varY * varY * Math.sin(4.0 * l0Rad)
                        - 1.25 * eccentEarthOrbit * eccentEarthOrbit * Math.sin(2.0 * geomMeanAnomRad)
        );

        double utcMinutes = ((unixSeconds / 60.0) % 1440.0 + 1440.0) % 1440.0;
        double trueSolarTimeMin = ((utcMinutes + eqOfTimeMin + 4.0 * lonDeg) % 1440.0 + 1440.0) % 1440.0;

        double hourAngleDeg = trueSolarTimeMin / 4.0 - 180.0;
        double hourAngleRad = Math.toRadians(hourAngleDeg);
        double latRad = Math.toRadians(Math.clamp(latDeg, -89.9, 89.9));

        double cosZenith = Math.clamp(
                Math.sin(latRad) * Math.sin(declinRad)
                        + Math.cos(latRad) * Math.cos(declinRad) * Math.cos(hourAngleRad),
                -1.0, 1.0
        );
        double zenithRad = Math.acos(cosZenith);
        double rawElevationDeg = 90.0 - Math.toDegrees(zenithRad);
        double elevationDeg = rawElevationDeg + atmosphericRefractionDeg(rawElevationDeg);

        double azimuthDeg;
        double denom = Math.cos(latRad) * Math.sin(zenithRad);
        if (Math.abs(denom) < 1e-6) {
            azimuthDeg = latDeg >= 0 ? 180.0 : 0.0;
        } else {
            double cosAz = Math.clamp((Math.sin(latRad) * cosZenith - Math.sin(declinRad)) / denom, -1.0, 1.0);
            double angle = Math.toDegrees(Math.acos(cosAz));
            azimuthDeg = hourAngleDeg > 0.0 ? mod360(angle + 180.0) : mod360(540.0 - angle);
        }

        double lunarPhase = ((jd - NEW_MOON_EPOCH_JD) / SYNODIC_MONTH_DAYS % 1.0 + 1.0) % 1.0;
        double lunarIllumination = 0.5 * (1.0 - Math.cos(2.0 * Math.PI * lunarPhase));

        double moonHourAngleRad = Math.toRadians(hourAngleDeg - lunarPhase * 360.0);
        double moonDeclinRad = -declinRad * Math.cos(2.0 * Math.PI * lunarPhase);
        double cosMoonZenith = Math.clamp(
                Math.sin(latRad) * Math.sin(moonDeclinRad)
                        + Math.cos(latRad) * Math.cos(moonDeclinRad) * Math.cos(moonHourAngleRad),
                -1.0, 1.0
        );
        double moonElevationDeg = 90.0 - Math.toDegrees(Math.acos(cosMoonZenith));

        return new SolarState(
                elevationDeg,
                azimuthDeg,
                Math.toDegrees(declinRad),
                hourAngleDeg,
                lunarPhase,
                lunarIllumination,
                moonElevationDeg
        );
    }

    /** Synthetic solar state when a player overrides time via {@code /zeit} or is in the main menu. */
    public static SolarState syntheticFromTicks(long dayTimeTicks, double lunarPhase, double lunarIllumination) {
        double frac = Math.floorMod(dayTimeTicks, 24000L) / 24000.0;
        // 0 = sunrise (ha=-90, el=0), 6000 = noon (ha=0, el=60), 12000 = sunset (ha=+90, el=0), 18000 = midnight (ha=180, el=-50)
        double angleRad = (frac - 0.25) * 2.0 * Math.PI;
        double sinVal = Math.cos(angleRad); // +1 at 6000, 0 at 0/12000, -1 at 18000
        double elevationDeg = sinVal >= 0.0 ? sinVal * 60.0 : sinVal * 50.0;
        double hourAngleDeg = ((frac - 0.25) * 360.0 + 540.0) % 360.0 - 180.0;
        double azimuthDeg = mod360(180.0 + hourAngleDeg);
        return new SolarState(elevationDeg, azimuthDeg, 0.0, hourAngleDeg, lunarPhase, lunarIllumination, -elevationDeg);
    }

    public static long equivalentDayTime(SolarState solar, long currentDayTime) {
        long absDay = currentDayTime < 0 ? -currentDayTime : currentDayTime;
        long dayIndex = Math.floorDiv(absDay, 24000L);
        return dayIndex * 24000L + equivalentTicksOfDay(solar);
    }

    public static long equivalentTicksOfDay(SolarState solar) {
        double el = solar.elevationDeg();
        boolean morning = solar.hourAngleDeg() <= 0.0;
        double ticks;
        if (el >= 0.0) {
            double noonProgress = el / (el + Math.abs(solar.hourAngleDeg()) * 0.35 + 1e-6);
            double dayOffset = 6000.0 * (1.0 - noonProgress);
            ticks = morning ? (6000.0 - dayOffset) : (6000.0 + dayOffset);
        } else if (el >= -6.0) {
            double t = (-el) / 6.0;
            ticks = morning ? (24000.0 - 1000.0 * t) : (12000.0 + 1000.0 * t);
        } else if (el >= -18.0) {
            double t = (-el - 6.0) / 12.0;
            ticks = morning ? (23000.0 - 2500.0 * t) : (13000.0 + 2500.0 * t);
        } else {
            double distFromMidnightDeg = Math.max(0.0, 180.0 - Math.abs(solar.hourAngleDeg()));
            double depth = -el - 18.0;
            double midnightProgress = depth / (depth + distFromMidnightDeg * 0.4 + 1e-6);
            double offset = 2500.0 * midnightProgress;
            ticks = morning ? (20500.0 - offset) : (15500.0 + offset);
        }
        return Math.floorMod(Math.round(ticks), 24000L);
    }

    /**
     * Realistic sky brightness scalar in {@code [0.002, 1.0]} driven by solar altitude, twilight phase,
     * lunar illumination, and weather attenuation.
     */
    public static float computeSkyDarken(SolarState solar, float cloudCover, float rainLevel, float thunderLevel) {
        double directSolar = solarCurve(solar.elevationDeg());
        double weatherAtten = (1.0 - cloudCover * 0.35) * (1.0 - rainLevel * 0.30) * (1.0 - thunderLevel * 0.35);
        double solarLit = directSolar * weatherAtten;

        double nightMask = Math.clamp((-solar.elevationDeg() - 1.0) / 8.0, 0.0, 1.0);
        double moonAltFactor = Math.clamp((solar.lunarElevationDeg() + 3.0) / 25.0, 0.0, 1.0);
        double cloudMoonAtten = (1.0 - cloudCover * 0.78) * (1.0 - rainLevel * 0.85);
        double moonLit = nightMask * (0.002 + 0.014 * solar.lunarIllumination() * moonAltFactor * cloudMoonAtten);

        return (float) Math.clamp(Math.max(solarLit, moonLit), 0.002, 1.0);
    }

    /** Unattenuated solar irradiance curve across day, civil, nautical, and astronomical twilight. */
    static double solarCurve(double elevationDeg) {
        if (elevationDeg >= 0.0) {
            double sinEl = Math.sin(Math.toRadians(Math.min(elevationDeg, 90.0)));
            return 0.24 + 0.76 * Math.pow(sinEl, 0.55);
        }
        if (elevationDeg >= -6.0) {
            double t = (-elevationDeg) / 6.0; // 0 at horizon -> 1 at civil dusk
            return 0.24 * Math.pow(0.032 / 0.24, Math.pow(t, 1.15));
        }
        if (elevationDeg >= -12.0) {
            double t = (-elevationDeg - 6.0) / 6.0;
            return 0.032 * Math.pow(0.006 / 0.032, t);
        }
        if (elevationDeg >= -18.0) {
            double t = (-elevationDeg - 12.0) / 6.0;
            return 0.006 * Math.pow(0.002 / 0.006, t);
        }
        return 0.002;
    }

    /** Sky light color tint for the 16x16 lightmap (natural daylight, warm golden/twilight, dark cool moonlight). */
    public static void skyLightTint(double elevationDeg, double lunarIllum, Vector3f out) {
        if (elevationDeg >= 10.0) {
            out.set(0.99f, 0.99f, 1.00f);
        } else if (elevationDeg >= 0.0) {
            float t = (float) (elevationDeg / 10.0);
            out.set(Mth.lerp(t, 1.00f, 0.99f), Mth.lerp(t, 0.76f, 0.99f), Mth.lerp(t, 0.56f, 1.00f));
        } else if (elevationDeg >= -6.0) {
            float t = (float) ((-elevationDeg) / 6.0);
            out.set(Mth.lerp(t, 1.00f, 0.42f), Mth.lerp(t, 0.76f, 0.48f), Mth.lerp(t, 0.56f, 0.76f));
        } else if (elevationDeg >= -12.0) {
            float t = (float) ((-elevationDeg - 6.0) / 6.0);
            out.set(Mth.lerp(t, 0.42f, 0.30f), Mth.lerp(t, 0.48f, 0.36f), Mth.lerp(t, 0.76f, 0.58f));
        } else {
            float moonBoost = (float) (0.06 * lunarIllum);
            out.set(0.28f + moonBoost, 0.34f + moonBoost, 0.54f + moonBoost);
        }
    }

    /**
     * Ambient light floor applied in {@code LightTexture}; drops near zero in dark nights
     * so unlit areas genuinely require artificial illumination.
     */
    public static float ambientFloor(float skyDarken) {
        float dayBlend = Mth.clamp((skyDarken - 0.02f) / 0.25f, 0.0f, 1.0f);
        return Mth.lerp(dayBlend, 0.001f, 0.04f);
    }

    /** Dampens player gamma slider at night so high Brightness cannot defeat dark nights. */
    public static float effectiveGamma(float userGamma, float skyDarken) {
        float darknessMask = 1.0f - Mth.clamp((skyDarken - 0.01f) / 0.16f, 0.0f, 1.0f);
        return userGamma * (1.0f - 0.88f * darknessMask);
    }

    public static Vec3 computeSkyColor(SolarState solar, Vec3 biomeSkyColor, float cloudCover, float rainLevel, float thunderLevel) {
        double el = solar.elevationDeg();
        float dayGain;
        float rTint = 1.0f;
        float gTint = 1.0f;
        float bTint = 1.0f;

        if (el >= 6.0) {
            dayGain = (float) Math.clamp(0.45 + 0.55 * Math.pow(Math.sin(Math.toRadians(Math.min(el, 90.0))), 0.45), 0.45, 1.0);
        } else if (el >= -2.0) {
            float t = (float) ((el + 2.0) / 8.0);
            dayGain = Mth.lerp(t, 0.11f, 0.45f);
            rTint = Mth.lerp(t, 0.85f, 1.0f);
            gTint = Mth.lerp(t, 0.78f, 1.0f);
            bTint = Mth.lerp(t, 1.05f, 1.0f);
        } else if (el >= -10.0) {
            float t = (float) ((-el - 2.0) / 8.0);
            dayGain = Mth.lerp(t, 0.012f, 0.11f);
            rTint = Mth.lerp(t, 0.65f, 0.85f);
            gTint = Mth.lerp(t, 0.70f, 0.78f);
            bTint = 1.10f;
        } else {
            double moonLift = 0.008 * solar.lunarIllumination() * Math.clamp((solar.lunarElevationDeg() + 3.0) / 25.0, 0.0, 1.0);
            dayGain = (float) (0.004 + moonLift);
            rTint = 0.65f;
            gTint = 0.75f;
            bTint = 1.15f;
        }

        double r = biomeSkyColor.x * dayGain * rTint;
        double g = biomeSkyColor.y * dayGain * gTint;
        double b = biomeSkyColor.z * dayGain * bTint;

        float overcastMix = Math.max(cloudCover * 0.65f, rainLevel * 0.75f);
        if (overcastMix > 0.0f) {
            double gray = (r * 0.3 + g * 0.59 + b * 0.11) * (1.0 - rainLevel * 0.35);
            r = Mth.lerp(overcastMix, r, gray);
            g = Mth.lerp(overcastMix, g, gray);
            b = Mth.lerp(overcastMix, b, gray * 1.05);
        }
        if (thunderLevel > 0.0f) {
            double storm = 1.0 - thunderLevel * 0.70;
            r *= storm;
            g *= storm;
            b *= storm;
        }
        return new Vec3(Math.clamp(r, 0.0, 1.0), Math.clamp(g, 0.0, 1.0), Math.clamp(b, 0.0, 1.0));
    }

    public static Vec3 computeCloudColor(SolarState solar, float cloudCover, float rainLevel, float thunderLevel) {
        double el = solar.elevationDeg();
        float lit;
        float r = 1.0f;
        float g = 1.0f;
        float b = 1.0f;
        if (el >= 6.0) {
            lit = (float) Math.clamp(0.60 + 0.40 * Math.sin(Math.toRadians(Math.min(el, 90.0))), 0.60, 1.0);
        } else if (el >= -3.0) {
            float t = (float) ((el + 3.0) / 9.0);
            lit = Mth.lerp(t, 0.12f, 0.60f);
            r = Mth.lerp(t, 1.05f, 1.0f);
            g = Mth.lerp(t, 0.72f, 1.0f);
            b = Mth.lerp(t, 0.68f, 1.0f);
        } else if (el >= -10.0) {
            float t = (float) ((-el - 3.0) / 7.0);
            lit = Mth.lerp(t, 0.015f, 0.12f);
            r = Mth.lerp(t, 0.70f, 1.05f);
            g = Mth.lerp(t, 0.74f, 0.72f);
            b = Mth.lerp(t, 0.90f, 0.68f);
        } else {
            double moonLift = 0.015 * solar.lunarIllumination() * Math.clamp((solar.lunarElevationDeg() + 3.0) / 25.0, 0.0, 1.0);
            lit = (float) (0.005 + moonLift);
            r = 0.70f;
            g = 0.76f;
            b = 0.95f;
        }

        float rainDark = 1.0f - rainLevel * 0.55f - cloudCover * 0.18f;
        float thunderDark = 1.0f - thunderLevel * 0.65f;
        float scale = Math.max(0.003f, lit * rainDark * thunderDark);
        return new Vec3(r * scale, g * scale, b * scale);
    }

    public static float computeStarBrightness(SolarState solar, float cloudCover, float rainLevel) {
        double el = solar.elevationDeg();
        if (el >= -1.5) return 0.0f;
        float twilight = (float) Math.clamp((-el - 1.5) / 10.5, 0.0, 1.0);
        float clearSky = (1.0f - Math.clamp(cloudCover * 1.1f, 0.0f, 1.0f)) * (1.0f - rainLevel);
        return twilight * twilight * 0.65f * clearSky;
    }

    public static float[] computeSunriseColor(double elevationDeg, float cloudCover, float rainLevel) {
        if (elevationDeg < -7.0 || elevationDeg > 6.5) {
            return null;
        }
        float peak = elevationDeg >= 0.0
                ? (float) (1.0 - elevationDeg / 6.5)
                : (float) (1.0 + elevationDeg / 7.0);
        peak = Mth.clamp(peak, 0.0f, 1.0f);
        float alpha = peak * peak * 0.85f * (1.0f - rainLevel * 0.75f) * (1.0f - cloudCover * 0.45f);
        if (alpha <= 0.01f) return null;

        float warm = (float) Math.clamp((elevationDeg + 7.0) / 13.5, 0.0, 1.0);
        return new float[]{
                0.85f + 0.15f * warm,
                0.22f + 0.42f * warm,
                0.15f + 0.10f * (1.0f - warm),
                alpha
        };
    }

    /**
     * Computes target near/far fog planes for night darkness and meteorological fog/mist.
     * In full night, limits distant visibility sharply (as outside), scaled subtly by moonlight and clouds.
     */
    public static float[] computeFogPlanes(float vanillaStart, float vanillaEnd, float skyDarken,
                                           float cloudCover, float rainLevel, float fogDensity, double lunarIllum) {
        float nightMask = Mth.clamp((0.09f - skyDarken) / 0.085f, 0.0f, 1.0f);
        float smoothNight = nightMask * nightMask * (3.0f - 2.0f * nightMask);

        float end = vanillaEnd;
        float start = vanillaStart;

        if (smoothNight > 0.001f) {
            float clearMoonVisibility = (float) (lunarIllum * (1.0f - cloudCover * 0.8f) * (1.0f - rainLevel * 0.85f));
            float nightEnd = Mth.lerp(clearMoonVisibility, 44.0f, 88.0f);
            float nightStart = Mth.lerp(clearMoonVisibility, 6.0f, 18.0f);
            end = Mth.lerp(smoothNight, end, Math.min(end, nightEnd));
            start = Mth.lerp(smoothNight, start, Math.min(start, nightStart));
        }

        float weatherFog = Math.max(fogDensity, rainLevel * 0.35f);
        if (weatherFog > 0.01f) {
            float mistEnd = Mth.lerp(weatherFog, end, 22.0f);
            float mistStart = Mth.lerp(weatherFog, start, 2.0f);
            end = Math.min(end, mistEnd);
            start = Math.min(start, mistStart);
        }

        return new float[]{Math.max(0.0f, start), Math.max(start + 4.0f, end)};
    }

    private static double atmosphericRefractionDeg(double rawElevationDeg) {
        if (rawElevationDeg > 85.0 || rawElevationDeg < -5.0) return 0.0;
        if (rawElevationDeg > 5.0) {
            double te = Math.tan(Math.toRadians(rawElevationDeg));
            return (58.1 / te - 0.07 / (te * te * te) + 0.000086 / Math.pow(te, 5)) / 3600.0;
        }
        if (rawElevationDeg > -0.575) {
            double approx = 1735.0 + rawElevationDeg * (-518.2 + rawElevationDeg * (103.4 + rawElevationDeg * (-12.79 + rawElevationDeg * 0.711)));
            return approx / 3600.0;
        }
        double te = Math.tan(Math.toRadians(rawElevationDeg));
        return (-20.772 / te) / 3600.0;
    }

    private static double mod360(double value) {
        double res = value % 360.0;
        return res < 0.0 ? res + 360.0 : res;
    }
}
