package de.niconagel.coremod.environment;

/**
 * Normalized weather state for a geographic location or player.
 *
 * @param rainLevel         0.0 (dry) to 1.0 (heavy downpour)
 * @param thunderLevel      0.0 (none) to 1.0 (severe thunderstorm)
 * @param cloudCover        0.0 (clear sky) to 1.0 (completely overcast)
 * @param fogDensity        0.0 (crystal clear) to 1.0 (dense fog)
 * @param precipitationType NONE, RAIN, SNOW, or SLEET
 * @param temperatureC      ambient air temperature in degrees Celsius
 * @param source            provider identifier ("brightsky", "open-meteo", "local-fallback", "override")
 * @param conditionLabel    human-readable summary for /wetter
 */
public record WeatherSnapshot(
        float rainLevel,
        float thunderLevel,
        float cloudCover,
        float fogDensity,
        PrecipitationType precipitationType,
        float temperatureC,
        String source,
        String conditionLabel
) {

    public static final WeatherSnapshot CLEAR = new WeatherSnapshot(
            0.0f, 0.0f, 0.1f, 0.0f, PrecipitationType.NONE, 15.0f, "clear", "Clear"
    );

    public enum PrecipitationType {
        NONE(0),
        RAIN(1),
        SNOW(2),
        SLEET(3);

        private final int id;

        PrecipitationType(int id) {
            this.id = id;
        }

        public int id() {
            return id;
        }

        public static PrecipitationType byId(int id) {
            for (PrecipitationType type : values()) {
                if (type.id == id) return type;
            }
            return NONE;
        }
    }

    public WeatherSnapshot clamped() {
        float r = Math.clamp(finiteOr(rainLevel, 0.0f), 0.0f, 1.0f);
        float t = Math.clamp(finiteOr(thunderLevel, 0.0f), 0.0f, 1.0f);
        float c = Math.clamp(finiteOr(cloudCover, 0.1f), 0.0f, 1.0f);
        float f = Math.clamp(finiteOr(fogDensity, 0.0f), 0.0f, 1.0f);
        float temp = Math.clamp(finiteOr(temperatureC, 15.0f), -100.0f, 70.0f);
        PrecipitationType safeType = precipitationType == null ? PrecipitationType.NONE : precipitationType;
        PrecipitationType p = r <= 0.02f ? PrecipitationType.NONE
                : (safeType == PrecipitationType.NONE ? PrecipitationType.RAIN : safeType);
        return new WeatherSnapshot(r, t, c, f, p, temp, source == null ? "unknown" : source,
                conditionLabel == null ? "" : conditionLabel);
    }

    private static float finiteOr(float value, float fallback) {
        return Float.isFinite(value) ? value : fallback;
    }

    /** Bilinearly blends four corner snapshots with weights {@code (1-fx)(1-fy)}, {@code fx(1-fy)}, {@code (1-fx)fy}, {@code fx*fy}. */
    public static WeatherSnapshot blend(WeatherSnapshot[] corners, double[] weights) {
        double totalWeight = 0.0;
        double rain = 0.0;
        double thunder = 0.0;
        double clouds = 0.0;
        double fog = 0.0;
        double temp = 0.0;
        double rainWeight = 0.0;
        double snowWeight = 0.0;

        WeatherSnapshot dominant = null;
        double bestWeight = -1.0;

        for (int i = 0; i < corners.length; i++) {
            WeatherSnapshot s = corners[i];
            double w = weights[i];
            if (s == null || w <= 0.0) continue;

            totalWeight += w;
            rain += s.rainLevel() * w;
            thunder += s.thunderLevel() * w;
            clouds += s.cloudCover() * w;
            fog += s.fogDensity() * w;
            temp += s.temperatureC() * w;

            if (s.rainLevel() > 0.02f) {
                switch (s.precipitationType()) {
                    case RAIN -> rainWeight += w * s.rainLevel();
                    case SNOW -> snowWeight += w * s.rainLevel();
                    case SLEET -> {
                        rainWeight += 0.5 * w * s.rainLevel();
                        snowWeight += 0.5 * w * s.rainLevel();
                    }
                    case NONE -> { }
                }
            }

            if (w > bestWeight) {
                bestWeight = w;
                dominant = s;
            }
        }

        if (totalWeight <= 0.0 || dominant == null) {
            return CLEAR;
        }

        float blendedRain = (float) (rain / totalWeight);
        float blendedThunder = (float) (thunder / totalWeight);
        float blendedClouds = (float) (clouds / totalWeight);
        float blendedFog = (float) (fog / totalWeight);
        float blendedTemp = (float) (temp / totalWeight);

        PrecipitationType precip;
        if (blendedRain <= 0.03f) {
            precip = PrecipitationType.NONE;
        } else if (rainWeight > 0.0 && snowWeight > 0.0) {
            double ratio = snowWeight / (rainWeight + snowWeight);
            if (ratio > 0.72) precip = PrecipitationType.SNOW;
            else if (ratio < 0.28) precip = PrecipitationType.RAIN;
            else precip = PrecipitationType.SLEET;
        } else if (snowWeight > 0.0) {
            precip = PrecipitationType.SNOW;
        } else {
            precip = PrecipitationType.RAIN;
        }

        return new WeatherSnapshot(
                blendedRain,
                blendedThunder,
                blendedClouds,
                blendedFog,
                precip,
                blendedTemp,
                dominant.source(),
                dominant.conditionLabel()
        ).clamped();
    }
}
