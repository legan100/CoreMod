package de.niconagel.coremod.client;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import de.niconagel.coremod.client.environment.ClientEnvironmentState;
import net.minecraft.ChatFormatting;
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

/**
 * Rollenabhängige Client-Tageszeit:
 * <ul>
 *     <li>Im Hauptmenü immer 12:00 (6000 Ticks).</li>
 *     <li>TF, FDL und Gast (Zuschauer) sehen immer die Serverzeit und können sie nicht ändern.</li>
 *     <li>Builder und Team haben je ihre eigene Zeit (per {@code /zeit <HH:MM>} oder Gameplay Settings).</li>
 * </ul>
 */
@EventBusSubscriber(modid = CoremodClient.MOD_ID, value = Dist.CLIENT)
public final class EigeneZeit {

    private static long sessionBuilderTicks = -1;
    private static long sessionTeamTicks = -1;
    private static long lastServerDayTime = 0L;
    private static boolean hasServerDayTime = false;
    private static boolean wasOverriding = false;

    private EigeneZeit() {
    }

    public static long currentTicks() {
        return currentTicks(MainMenuClient.inMenu || MainMenuClient.awaitingMenu(), MainMenuClient.activeJob());
    }

    private static long currentTicks(boolean inMenu, String job) {
        return GameplaySettings.resolveWorldTime(
                inMenu,
                job,
                GameplaySettings.get(),
                sessionBuilderTicks,
                sessionTeamTicks
        );
    }

    static void setBuilderTicks(long ticks) {
        long normalized = ticks < 0 ? -1L : Math.floorMod(ticks, 24000);
        sessionBuilderTicks = normalized;
        if (GameplaySettings.rememberPersonalTime()) GameplaySettings.setBuilderTimeTicks(normalized);
        apply();
    }

    static void setTeamTicks(long ticks) {
        long normalized = ticks < 0 ? -1L : Math.floorMod(ticks, 24000);
        sessionTeamTicks = normalized;
        if (GameplaySettings.rememberPersonalTime()) GameplaySettings.setTeamTimeTicks(normalized);
        apply();
    }

    static void resetSession() {
        sessionBuilderTicks = -1;
        sessionTeamTicks = -1;
        apply();
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("zeit")
                .executes(context -> {
                    if (!checkEditable(context)) return 0;
                    long ticks = currentTicks();
                    context.getSource().sendSuccess(() -> Component.literal(ticks < 0
                            ? "Du siehst die Zeit des Servers. Eigene Zeit: /zeit <HH:MM>"
                            : "Eigene Zeit aktiv (" + GameplaySettings.formatTicks(ticks) + "). Zurück zur Serverzeit: /zeit server"), false);
                    return 1;
                })
                .then(Commands.literal("server").executes(context -> {
                    if (!checkEditable(context)) return 0;
                    applyForActiveRole(-1);
                    context.getSource().sendSuccess(() -> Component.literal("Du siehst wieder die Zeit des Servers."), false);
                    return 1;
                }))
                .then(Commands.argument("uhrzeit", StringArgumentType.greedyString()).executes(EigeneZeit::set)));
    }

    private static boolean checkEditable(CommandContext<CommandSourceStack> context) {
        boolean inMenu = MainMenuClient.inMenu || MainMenuClient.awaitingMenu();
        String job = MainMenuClient.activeJob();
        if (GameplaySettings.canChangeTime(inMenu, job)) return true;

        String label = switch (job == null ? "" : job.toUpperCase()) {
            case "TF" -> "TF";
            case "FDL" -> "FDL";
            case "ZUSCHAUER" -> "Gast";
            default -> "diese Rolle";
        };
        context.getSource().sendFailure(Component.literal(inMenu
                ? "Im Hauptmenü ist die Zeit immer 12:00."
                : "Als " + label + " kannst du die Zeit nicht ändern (immer Serverzeit).")
                .withStyle(ChatFormatting.RED));
        return false;
    }

    private static void applyForActiveRole(long ticks) {
        if ("TEAM".equalsIgnoreCase(MainMenuClient.activeJob())) setTeamTicks(ticks);
        else setBuilderTicks(ticks);
    }

    private static int set(CommandContext<CommandSourceStack> context) {
        if (!checkEditable(context)) return 0;
        String input = StringArgumentType.getString(context, "uhrzeit").trim();
        String[] parts = input.split(":");
        try {
            int hour = Integer.parseInt(parts[0]);
            int minute = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            if (parts.length > 2 || hour < 0 || hour > 23 || minute < 0 || minute > 59) throw new NumberFormatException();
            // Minecraft-Tag beginnt um 06:00
            applyForActiveRole(Math.floorMod((hour - 6) * 1000 + minute * 1000 / 60, 24000));
        } catch (NumberFormatException e) {
            context.getSource().sendFailure(Component.literal("Uhrzeit als HH:MM angeben, z.B. /zeit 14:30"));
            return 0;
        }
        context.getSource().sendSuccess(() -> Component.literal("Deine Zeit: " + input + " (nur für dich)"), false);
        return 1;
    }

    static long targetDayTime(long referenceDayTime, long customTicks) {
        // Tag (Mondphase) vom Server behalten; negative Serverzeit kodiert nur doDaylightCycle=false
        long absTime = referenceDayTime < 0L ? -referenceDayTime : referenceDayTime;
        return Math.floorDiv(absTime, 24000L) * 24000L + customTicks;
    }

    /**
     * Wird beim Empfang von {@code ClientboundSetTimePacket} aufgerufen, damit die Serverzeit nie direkt ins
     * {@link ClientLevel} geschrieben wird, solange eine eigene Client-Zeit aktiv ist (verhindert Flackern zwischen Frames).
     */
    public static long onServerTimePacket(long serverDayTime) {
        long custom = currentTicks();
        long resolved = resolveServerTimePacket(serverDayTime, custom);
        if (custom < 0L) {
            ClientLevel level = Minecraft.getInstance() != null ? Minecraft.getInstance().level : null;
            if (ClientEnvironmentState.isRealTimeMode(level)) {
                return ClientEnvironmentState.resolveRealDayTime(resolved);
            }
        }
        return resolved;
    }

    static long resolveServerTimePacket(long serverDayTime, long customTicks) {
        lastServerDayTime = serverDayTime;
        hasServerDayTime = true;
        if (customTicks < 0L) {
            wasOverriding = false;
            return serverDayTime;
        }
        wasOverriding = true;
        return targetDayTime(serverDayTime, customTicks);
    }

    /**
     * Verhindert, dass {@code ClientLevel.tickTime()} die eigene Client-Zeit um 1 Tick weiterschiebt,
     * und hält gleichzeitig die gemerkte Serverzeit aktuell.
     *
     * @return Ziel-Tageszeit oder {@link Long#MIN_VALUE}, wenn Vanilla normal ticken soll.
     */
    public static long onClientTickTime(long currentLevelDayTime, long delta) {
        long custom = currentTicks();
        long resolved = resolveClientTickTime(currentLevelDayTime, delta, custom);
        if (resolved == Long.MIN_VALUE) {
            ClientLevel level = Minecraft.getInstance() != null ? Minecraft.getInstance().level : null;
            if (ClientEnvironmentState.isRealTimeMode(level)) {
                long ref = hasServerDayTime ? lastServerDayTime : currentLevelDayTime;
                return ClientEnvironmentState.resolveRealDayTime(ref);
            }
        }
        return resolved;
    }

    static long resolveClientTickTime(long currentLevelDayTime, long delta, long customTicks) {
        if (customTicks < 0L) {
            if (hasServerDayTime && lastServerDayTime >= 0L) {
                lastServerDayTime += delta;
            }
            return Long.MIN_VALUE;
        }
        if (hasServerDayTime && lastServerDayTime >= 0L) {
            lastServerDayTime += delta;
        }
        wasOverriding = true;
        long reference = hasServerDayTime ? lastServerDayTime : currentLevelDayTime;
        return targetDayTime(reference, customTicks);
    }

    /**
     * Sichert {@code ClientLevel.setDayTime(long)} und {@code ClientLevelData.setDayTime(long)} direkt ab,
     * sodass auch Aufrufe außerhalb von {@code handleSetTime}/{@code tickTime} die Serverzeit nicht kurzzeitig setzen können.
     */
    public static long onSetDayTime(long dayTime) {
        long custom = currentTicks();
        long resolved = resolveSetDayTime(dayTime, custom);
        if (custom < 0L) {
            ClientLevel level = Minecraft.getInstance() != null ? Minecraft.getInstance().level : null;
            if (ClientEnvironmentState.isRealTimeMode(level)) {
                long ref = hasServerDayTime ? lastServerDayTime : dayTime;
                return ClientEnvironmentState.resolveRealDayTime(ref);
            }
        }
        return resolved;
    }

    static long resolveSetDayTime(long dayTime, long customTicks) {
        if (customTicks < 0L) {
            return dayTime;
        }
        wasOverriding = true;
        long reference = hasServerDayTime ? lastServerDayTime : dayTime;
        return targetDayTime(reference, customTicks);
    }

    public static void onLevelChanged(ClientLevel level) {
        resetServerTime();
        if (level == null) return;
        long ticks = currentTicks();
        if (ticks >= 0L) {
            wasOverriding = true;
            long target = targetDayTime(level.getDayTime(), ticks);
            if (level.getDayTime() != target) {
                level.setDayTime(target);
            }
        }
    }

    static void resetServerTime() {
        lastServerDayTime = 0L;
        hasServerDayTime = false;
        wasOverriding = false;
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Pre event) {
        apply();
    }

    private static void apply() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        ClientLevel level = mc.level;
        if (level == null) return;
        long ticks = currentTicks();
        if (ticks >= 0L) {
            wasOverriding = true;
            long reference = hasServerDayTime ? lastServerDayTime : level.getDayTime();
            long targetDayTime = targetDayTime(reference, ticks);
            if (level.getDayTime() != targetDayTime) {
                level.setDayTime(targetDayTime);
            }
        } else if (ClientEnvironmentState.isRealTimeMode(level)) {
            wasOverriding = false;
            long reference = hasServerDayTime ? lastServerDayTime : level.getDayTime();
            long targetDayTime = ClientEnvironmentState.resolveRealDayTime(reference);
            if (level.getDayTime() != targetDayTime) {
                level.setDayTime(targetDayTime);
            }
        } else if (wasOverriding) {
            wasOverriding = false;
            if (hasServerDayTime) {
                level.setDayTime(lastServerDayTime);
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        resetServerTime();
        if (!GameplaySettings.rememberPersonalTime()) resetSession();
    }
}
