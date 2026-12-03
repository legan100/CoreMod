package de.niconagel.coremod.environment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeatherConfigTest {

    @Test
    void loadsValidYamlAndRejectsUnsafeTags(@TempDir Path dir) throws IOException {
        Path valid = dir.resolve("valid.yml");
        Files.writeString(valid, """
                enabled: false
                provider-order: open-meteo-first
                grid-step-deg: 0.05
                cache-ttl-minutes: 10
                stale-fallback-minutes: 90
                suppress-vanilla-weather: false
                """);
        WeatherConfig.load(valid);
        WeatherConfig.Config loaded = WeatherConfig.get();
        assertFalse(loaded.enabled());
        assertEquals("open-meteo-first", loaded.providerOrder());
        assertEquals(0.05, loaded.gridStepDeg());
        assertEquals(10, loaded.cacheTtlMinutes());
        assertEquals(90, loaded.staleFallbackMinutes());
        assertFalse(loaded.suppressVanillaWeather());

        Path malicious = dir.resolve("unsafe.yml");
        Files.writeString(malicious, """
                enabled: !!java.lang.ProcessBuilder ["calc"]
                """);
        WeatherConfig.load(malicious);
        assertEquals(WeatherConfig.Config.DEFAULT, WeatherConfig.get());

        // Restore default in static state after test
        Path defaults = dir.resolve("defaults.yml");
        WeatherConfig.load(defaults);
        assertTrue(Files.exists(defaults));
        assertEquals(WeatherConfig.Config.DEFAULT, WeatherConfig.get());
    }
}
