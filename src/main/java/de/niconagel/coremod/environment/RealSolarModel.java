package de.niconagel.coremod.environment;

import java.time.Instant;

/**
 * Astronomical solar & lunar position model (NOAA / Meeus equations) and realistic daylight/twilight mapping.
 * <p>
 * Depends solely on UTC {@link Instant} and real-world {@code (lat, lon)}, so seasonal solar altitude,
 * twilight duration, and East-West solar shift work continuously across all coordinates without timezone jumps.
 */
public final class RealSolarModel {

    private static final double J2000_JD = 2451545.0;
    private static final double UNIX_EPOCH_JD = 2440587.5;
    private static final double NEW_MOON_EPOCH_JD = 2451550.09766;
    private static final double SYNODIC_MONTH_DAYS = 29.530588853;

    private RealSolarModel() {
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
        public boolean isDay() {
            return elevationDeg >= 0.0;
        }

        public boolean isFullNight() {
            return elevationDeg <= -12.0;
        }
    }

    /** Computes solar & lunar geometry at {@code instant} and {@code (latDeg, lonDeg)}. */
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

        double sinDeclin = Math.sin(obliqCorrRad) * Math.sin(sunAppLongRad);
        double declinRad = Math.asin(Math.clamp(sinDeclin, -1.0, 1.0));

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

    /**
     * Maps solar elevation and hour angle onto Minecraft's 24,000-tick day cycle while preserving the server day count.
     * <ul>
     *     <li>{@code 0} = sunrise ({@code α = 0°}), {@code 6000} = solar noon, {@code 12000} = sunset ({@code α = 0°})</li>
     *     <li>{@code 13000} = end of civil dusk ({@code α = -6°}), {@code 18000} = solar midnight</li>
     *     <li>{@code 23000} = start of civil dawn ({@code α = -6°})</li>
     * </ul>
     * This ensures {@link de.niconagel.coremod.block.WindowLightSimulation} and Vanilla time consumers trigger at real dusk/dawn
     * across both short winter days and long summer days.
     */
    public static long equivalentDayTime(SolarState solar, long currentDayTime) {
        long absDay = currentDayTime < 0 ? -currentDayTime : currentDayTime;
        long dayIndex = Math.floorDiv(absDay, 24000L);
        long ticks = equivalentTicksOfDay(solar);
        return dayIndex * 24000L + ticks;
    }

    public static long equivalentTicksOfDay(SolarState solar) {
        double el = solar.elevationDeg();
        boolean morning = solar.hourAngleDeg() <= 0.0;

        double ticks;
        if (el >= 0.0) {
            // 0 at sunrise (el=0), 6000 at solar noon (ha=0), 12000 at sunset (el=0), continuous in every season
            double noonProgress = el / (el + Math.abs(solar.hourAngleDeg()) * 0.35 + 1e-6);
            double dayOffset = 6000.0 * (1.0 - noonProgress);
            ticks = morning ? (6000.0 - dayOffset) : (6000.0 + dayOffset);
        } else if (el >= -6.0) {
            // Civil twilight: 0..1000 ticks after sunset (12000..13000) or before sunrise (23000..24000)
            double t = (-el) / 6.0;
            ticks = morning ? (24000.0 - 1000.0 * t) : (12000.0 + 1000.0 * t);
        } else if (el >= -18.0) {
            // Nautical & astronomical twilight: 13000..15500 (evening) / 20500..23000 (morning)
            double t = (-el - 6.0) / 12.0;
            ticks = morning ? (23000.0 - 2500.0 * t) : (13000.0 + 2500.0 * t);
        } else {
            // Deep night: continuous 15500 -> 18000 (solar midnight, |ha|=180) -> 20500
            double distFromMidnightDeg = Math.max(0.0, 180.0 - Math.abs(solar.hourAngleDeg()));
            double depth = -el - 18.0;
            double midnightProgress = depth / (depth + distFromMidnightDeg * 0.4 + 1e-6);
            double offset = 2500.0 * midnightProgress;
            ticks = morning ? (20500.0 - offset) : (15500.0 + offset);
        }
        return Math.floorMod(Math.round(ticks), 24000L);
    }

    private static double atmosphericRefractionDeg(double rawElevationDeg) {
        if (rawElevationDeg > 85.0 || rawElevationDeg < -5.0) {
            return 0.0;
        }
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
