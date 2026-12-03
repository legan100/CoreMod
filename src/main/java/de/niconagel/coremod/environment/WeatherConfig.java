package de.niconagel.coremod.environment;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Server configuration for coordinate-accurate real-time lighting and per-player weather ({@code CoreMod/weather.yml}).
 */
public final class WeatherConfig {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Path CONFIG_FILE = Path.of("CoreMod/weather.yml");
    private static final long MAX_CONFIG_BYTES = 64L * 1024L;

    private static volatile Config current = Config.DEFAULT;

    private WeatherConfig() {
    }

    public record Config(
            boolean enabled,
            String providerOrder,
            double gridStepDeg,
            int cacheTtlMinutes,
            int staleFallbackMinutes,
            boolean suppressVanillaWeather
    ) {
        public static final Config DEFAULT = new Config(
                true,
                "brightsky-first",
                0.025,
                5,
                60,
                true
        );

        public Config sanitized() {
            String order = "open-meteo-first".equalsIgnoreCase(providerOrder)
                    ? "open-meteo-first"
                    : "brightsky-first";
            double safeStep = (!Double.isFinite(gridStepDeg) || gridStepDeg <= 0) ? DEFAULT.gridStepDeg : gridStepDeg;
            return new Config(
                    enabled,
                    order,
                    Math.clamp(safeStep, 0.005, 0.25),
                    Math.clamp(cacheTtlMinutes <= 0 ? DEFAULT.cacheTtlMinutes : cacheTtlMinutes, 1, 60),
                    Math.clamp(staleFallbackMinutes <= 0 ? DEFAULT.staleFallbackMinutes : staleFallbackMinutes, 5, 360),
                    suppressVanillaWeather
            );
        }
    }

    public static Config get() {
        return current;
    }

    public static void load() {
        load(CONFIG_FILE);
    }

    static void load(Path file) {
        try {
            if (!Files.exists(file)) {
                writeDefault(file);
                current = Config.DEFAULT;
                return;
            }
            if (Files.size(file) > MAX_CONFIG_BYTES) {
                LOGGER.warn("[CoreMod] {} ist zu groß (>{} Bytes), nutze Standardwerte", file, MAX_CONFIG_BYTES);
                current = Config.DEFAULT;
                return;
            }
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            LoaderOptions loaderOptions = new LoaderOptions();
            loaderOptions.setAllowDuplicateKeys(false);
            loaderOptions.setMaxAliasesForCollections(50);
            loaderOptions.setNestingDepthLimit(10);
            loaderOptions.setCodePointLimit((int) MAX_CONFIG_BYTES);
            Yaml yaml = new Yaml(new SafeConstructor(loaderOptions));
            Object loaded = yaml.load(raw);
            if (!(loaded instanceof Map<?, ?> map)) {
                current = Config.DEFAULT;
                return;
            }
            current = new Config(
                    boolVal(map.get("enabled"), Config.DEFAULT.enabled()),
                    strVal(map.get("provider-order"), Config.DEFAULT.providerOrder()),
                    doubleVal(map.get("grid-step-deg"), Config.DEFAULT.gridStepDeg()),
                    intVal(map.get("cache-ttl-minutes"), Config.DEFAULT.cacheTtlMinutes()),
                    intVal(map.get("stale-fallback-minutes"), Config.DEFAULT.staleFallbackMinutes()),
                    boolVal(map.get("suppress-vanilla-weather"), Config.DEFAULT.suppressVanillaWeather())
            ).sanitized();
        } catch (Exception e) {
            LOGGER.warn("[CoreMod] Konnte {} nicht laden, nutze Standardwerte", file, e);
            current = Config.DEFAULT;
        }
    }

    private static void writeDefault(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("enabled", Config.DEFAULT.enabled());
        defaults.put("provider-order", Config.DEFAULT.providerOrder());
        defaults.put("grid-step-deg", Config.DEFAULT.gridStepDeg());
        defaults.put("cache-ttl-minutes", Config.DEFAULT.cacheTtlMinutes());
        defaults.put("stale-fallback-minutes", Config.DEFAULT.staleFallbackMinutes());
        defaults.put("suppress-vanilla-weather", Config.DEFAULT.suppressVanillaWeather());

        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setPrettyFlow(true);
        Files.writeString(file, new Yaml(new SafeConstructor(new LoaderOptions()), new org.yaml.snakeyaml.representer.Representer(options), options).dump(defaults), StandardCharsets.UTF_8);
    }

    private static boolean boolVal(Object v, boolean def) {
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) return Boolean.parseBoolean(s);
        return def;
    }

    private static String strVal(Object v, String def) {
        return v != null ? v.toString() : def;
    }

    private static double doubleVal(Object v, double def) {
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof String s) {
            try {
                return Double.parseDouble(s);
            } catch (NumberFormatException ignored) { }
        }
        return def;
    }

    private static int intVal(Object v, int def) {
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try {
                return Integer.parseInt(s);
            } catch (NumberFormatException ignored) { }
        }
        return def;
    }
}
