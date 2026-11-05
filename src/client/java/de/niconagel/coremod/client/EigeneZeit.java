package de.niconagel.coremod.client;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

/**
 * /zeit &lt;HH:MM&gt;: eigene Tageszeit nur auf diesem Client, die Echtzeit des Servers gilt für alle anderen weiter.
 * /zeit server: zurück zur Zeit des Servers. Läuft nur im Client, der Server bekommt den Befehl nie zu sehen.
 */
@EventBusSubscriber(modid = CoremodClient.MOD_ID, value = Dist.CLIENT)
public final class EigeneZeit {

    /** Tageszeit in Ticks (0 = 06:00), -1 = die des Servers. */
    private static long time = -1;

    private EigeneZeit() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("zeit")
                .executes(context -> {
                    context.getSource().sendSuccess(() -> Component.literal(time < 0
                            ? "Du siehst die Zeit des Servers. Eigene Zeit: /zeit <HH:MM>"
                            : "Eigene Zeit aktiv. Zurück zur Serverzeit: /zeit server"), false);
                    return 1;
                })
                .then(Commands.literal("server").executes(context -> {
                    time = -1;
                    context.getSource().sendSuccess(() -> Component.literal("Du siehst wieder die Zeit des Servers."), false);
                    return 1;
                }))
                .then(Commands.argument("uhrzeit", StringArgumentType.greedyString()).executes(EigeneZeit::set)));
    }

    private static int set(CommandContext<CommandSourceStack> context) {
        String input = StringArgumentType.getString(context, "uhrzeit").trim();
        String[] parts = input.split(":");
        try {
            int hour = Integer.parseInt(parts[0]);
            int minute = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            if (parts.length > 2 || hour < 0 || hour > 23 || minute < 0 || minute > 59) throw new NumberFormatException();
            // Minecraft-Tag beginnt um 06:00
            time = Math.floorMod((hour - 6) * 1000 + minute * 1000 / 60, 24000);
        } catch (NumberFormatException e) {
            context.getSource().sendFailure(Component.literal("Uhrzeit als HH:MM angeben, z.B. /zeit 14:30"));
            return 0;
        }
        context.getSource().sendSuccess(() -> Component.literal("Deine Zeit: " + input + " (nur für dich)"), false);
        return 1;
    }

    // Der Server schickt jede Sekunde seine Zeit: vor jedem Tick (Himmelshelligkeit) und jedem Bild wieder überschreiben

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Pre event) {
        apply();
    }

    @SubscribeEvent
    public static void onFrame(RenderFrameEvent.Pre event) {
        apply();
    }

    private static void apply() {
        ClientLevel level = Minecraft.getInstance().level;
        if (time < 0 || level == null) return;
        // Tag (Mondphase) vom Server behalten
        level.setDayTime(Math.floorDiv(level.getDayTime(), 24000) * 24000 + time);
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        time = -1;
    }
}
