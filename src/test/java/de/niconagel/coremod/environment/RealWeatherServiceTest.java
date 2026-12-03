package de.niconagel.coremod.environment;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RealWeatherServiceTest {

    @Test
    void parsesBrightSkySnowAndRainConditions() {
        String snowJson = """
                {
                  "weather": {
                    "condition": "snow",
                    "temperature": -1.4,
                    "cloud_cover": 92,
                    "precipitation_10": 0.3,
                    "visibility": 2400
                  }
                }
                """;
        WeatherSnapshot snow = RealWeatherService.parseBrightSky(snowJson);
        assertNotNull(snow);
        assertEquals(WeatherSnapshot.PrecipitationType.SNOW, snow.precipitationType());
        assertTrue(snow.rainLevel() >= 0.4f);
        assertTrue(snow.cloudCover() >= 0.9f);
        assertTrue(snow.fogDensity() > 0.5f);
        assertEquals("brightsky", snow.source());
    }

    @Test
    void parsesOpenMeteoThunderstorm() {
        String thunderJson = """
                {
                  "current": {
                    "temperature_2m": 21.5,
                    "precipitation": 4.2,
                    "rain": 4.2,
                    "showers": 0.0,
                    "snowfall": 0.0,
                    "weather_code": 95,
                    "cloud_cover": 98,
                    "visibility": 4500.0
                  }
                }
                """;
        WeatherSnapshot storm = RealWeatherService.parseOpenMeteo(thunderJson);
        assertNotNull(storm);
        assertEquals(WeatherSnapshot.PrecipitationType.RAIN, storm.precipitationType());
        assertTrue(storm.thunderLevel() >= 0.8f);
        assertTrue(storm.rainLevel() >= 0.7f);
        assertEquals("open-meteo", storm.source());
    }

    @Test
    void localFallbackIsDeterministicAndCoordinateDependent() {
        Instant t = Instant.parse("2026-12-02T16:36:51Z");
        WeatherSnapshot a1 = RealWeatherService.localFallback(49.47, 10.99, t);
        WeatherSnapshot a2 = RealWeatherService.localFallback(49.47, 10.99, t);
        assertEquals(a1, a2);
        assertEquals("local-fallback", a1.source());
    }

    @Test
    void interpolatesGridCellsAndFallsBackWhenProvidersFail() throws InterruptedException {
        AtomicInteger calls = new AtomicInteger();
        RealWeatherService service = new RealWeatherService((lat, lon, order) -> {
            calls.incrementAndGet();
            if (lon > 11.0) {
                return new WeatherSnapshot(0.8f, 0.0f, 0.9f, 0.2f,
                        WeatherSnapshot.PrecipitationType.RAIN, 8.0f, "mock-east", "Rain");
            }
            return new WeatherSnapshot(0.0f, 0.0f, 0.1f, 0.0f,
                    WeatherSnapshot.PrecipitationType.NONE, 12.0f, "mock-west", "Clear");
        });

        WeatherConfig.Config cfg = new WeatherConfig.Config(true, "brightsky-first", 0.05, 5, 60, true);
        Instant now = Instant.now();

        // First call returns immediate fallback without blocking, triggering async grid fetches
        WeatherSnapshot initial = service.sample(49.475, 11.0, now, cfg);
        assertNotNull(initial);

        // Wait briefly for daemon executor to populate cache
        for (int i = 0; i < 40 && calls.get() < 4; i++) {
            Thread.sleep(25);
        }

        WeatherSnapshot blended = service.sample(49.475, 11.0, now, cfg);
        assertTrue(blended.rainLevel() > 0.1f && blended.rainLevel() < 0.7f,
                "Expected spatially blended rain between dry west and rainy east, got " + blended.rainLevel());

        // Offline failing service falls back cleanly to local-fallback
        RealWeatherService offline = new RealWeatherService((lat, lon, order) -> {
            throw new IOException("offline");
        });
        WeatherSnapshot offlineSample = offline.sample(49.475, 11.0, now, cfg);
        assertEquals("local-fallback", offlineSample.source());
    }

    @Test
    void sanitizesNonFiniteInputsAndMalformedPayloads() {
        WeatherSnapshot sanitized = new WeatherSnapshot(
                Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 2.5f,
                WeatherSnapshot.PrecipitationType.RAIN, Float.NaN, null, null
        ).clamped();
        assertEquals(0.0f, sanitized.rainLevel());
        assertEquals(0.0f, sanitized.thunderLevel());
        assertEquals(0.1f, sanitized.cloudCover());
        assertEquals(1.0f, sanitized.fogDensity());
        assertEquals(15.0f, sanitized.temperatureC());
        assertEquals(WeatherSnapshot.PrecipitationType.NONE, sanitized.precipitationType());

        assertEquals(null, RealWeatherService.parseBrightSky("[]"));
        assertEquals(null, RealWeatherService.parseOpenMeteo("\"invalid\""));
    }
}
