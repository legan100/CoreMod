package de.niconagel.coremod.commands;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import de.niconagel.coremod.api.Permissions;
import de.niconagel.coremod.environment.EnvironmentSyncController;
import de.niconagel.coremod.environment.GeoProjection;
import de.niconagel.coremod.environment.RealSolarModel;
import de.niconagel.coremod.environment.WeatherSnapshot;
import de.niconagel.coremod.permission.PermissionManager;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.time.Instant;
import java.util.Locale;

/**
 * Displays real-world coordinates, solar geometry, and per-player weather at the player's location,
 * plus an admin debug subcommand to test weather states.
 */
public final class WetterCommand {

    private WetterCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(
                Commands.literal("wetter")
                        .executes(ctx -> showStatus(ctx.getSource()))
                        .then(Commands.literal("debug")
                                .requires(PermissionManager.require(Permissions.COMMAND_WETTER_DEBUG))
                                .then(Commands.literal("auto").executes(ctx -> setDebug(ctx.getSource(), null, "Live (Auto)")))
                                .then(Commands.literal("clear").executes(ctx -> setDebug(ctx.getSource(),
                                        new WeatherSnapshot(0.0f, 0.0f, 0.05f, 0.0f, WeatherSnapshot.PrecipitationType.NONE, 16.0f, "override", "Clear"),
                                        "Clear")))
                                .then(Commands.literal("overcast").executes(ctx -> setDebug(ctx.getSource(),
                                        new WeatherSnapshot(0.0f, 0.0f, 0.95f, 0.1f, WeatherSnapshot.PrecipitationType.NONE, 10.0f, "override", "Overcast"),
                                        "Overcast")))
                                .then(Commands.literal("rain").executes(ctx -> setDebug(ctx.getSource(),
                                        new WeatherSnapshot(0.75f, 0.0f, 0.90f, 0.25f, WeatherSnapshot.PrecipitationType.RAIN, 9.0f, "override", "Rain"),
                                        "Rain")))
                                .then(Commands.literal("snow").executes(ctx -> setDebug(ctx.getSource(),
                                        new WeatherSnapshot(0.70f, 0.0f, 0.85f, 0.30f, WeatherSnapshot.PrecipitationType.SNOW, -2.0f, "override", "Snow"),
                                        "Snow")))
                                .then(Commands.literal("sleet").executes(ctx -> setDebug(ctx.getSource(),
                                        new WeatherSnapshot(0.70f, 0.0f, 0.90f, 0.30f, WeatherSnapshot.PrecipitationType.SLEET, 1.0f, "override", "Sleet"),
                                        "Sleet")))
                                .then(Commands.literal("thunder").executes(ctx -> setDebug(ctx.getSource(),
                                        new WeatherSnapshot(0.95f, 1.0f, 1.0f, 0.40f, WeatherSnapshot.PrecipitationType.RAIN, 19.0f, "override", "Thunderstorm"),
                                        "Thunderstorm")))
                                .then(Commands.literal("fog").executes(ctx -> setDebug(ctx.getSource(),
                                        new WeatherSnapshot(0.0f, 0.0f, 0.85f, 0.90f, WeatherSnapshot.PrecipitationType.NONE, 3.0f, "override", "Dense Fog"),
                                        "Dense Fog"))))
        );
    }

    private static int showStatus(CommandSourceStack source) {
        ServerPlayer player;
        try {
            player = source.getPlayerOrException();
        } catch (CommandSyntaxException e) {
            return 0;
        }

        GeoProjection.LatLon latLon = GeoProjection.toLatLon(player.getX(), player.getZ());
        RealSolarModel.SolarState solar = RealSolarModel.compute(Instant.now(), latLon.lat(), latLon.lon());
        WeatherSnapshot weather = EnvironmentSyncController.currentWeatherFor(player);

        String coords = String.format(Locale.ROOT, "%.5f°N, %.5f°E", latLon.lat(), latLon.lon());
        String sunInfo = String.format(Locale.ROOT, "Sonne: %.1f° Höhe / %.0f° Azimut | Mond: %.0f%%",
                solar.elevationDeg(), solar.azimuthDeg(), solar.lunarIllumination() * 100.0);
        String weatherInfo = String.format(Locale.ROOT,
                "Wetter: %s | %.1f°C | Wolken %.0f%% | Regen %.0f%% | Nebel %.0f%% [%s]",
                weather.conditionLabel(),
                weather.temperatureC(),
                weather.cloudCover() * 100.0f,
                weather.rainLevel() * 100.0f,
                weather.fogDensity() * 100.0f,
                weather.source());

        player.sendSystemMessage(Component.literal("Position: " + coords).withStyle(ChatFormatting.AQUA));
        player.sendSystemMessage(Component.literal(sunInfo).withStyle(ChatFormatting.YELLOW));
        player.sendSystemMessage(Component.literal(weatherInfo).withStyle(ChatFormatting.GRAY));
        return 1;
    }

    private static int setDebug(CommandSourceStack source, WeatherSnapshot snapshot, String label) {
        ServerPlayer player;
        try {
            player = source.getPlayerOrException();
        } catch (CommandSyntaxException e) {
            return 0;
        }
        EnvironmentSyncController.setPlayerOverride(player.getUUID(), snapshot);
        EnvironmentSyncController.syncPlayer(player, true);
        player.sendSystemMessage(Component.literal("Wetter-Modus gesetzt: " + label).withStyle(ChatFormatting.GREEN));
        return 1;
    }
}
