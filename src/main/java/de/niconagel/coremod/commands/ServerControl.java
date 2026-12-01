package de.niconagel.coremod.commands;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import de.niconagel.coremod.api.Permissions;
import de.niconagel.coremod.permission.PermissionManager;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * {@code /stopserver [Minuten]} und {@code /restartserver [Minuten]}:
 * fährt den Server sofort (ohne Angabe) oder nach Ablauf des Countdowns sauber herunter.
 * Kündigt alle 5 Minuten sowie in den letzten 5 Minuten jede Minute im Chat an.
 * {@code cancel} bricht einen laufenden Countdown ab.
 */
@EventBusSubscriber(value = Dist.DEDICATED_SERVER)
public final class ServerControl {

    private static final int MAX_MINUTES = 10_080;
    private static final String BORDER = "-----------------------------";
    private static final Scheduler SCHEDULER = new Scheduler(System::nanoTime);

    enum Action {
        STOP("SERVER-STOPP", ChatFormatting.RED, "heruntergefahren",
                "Der Server wird jetzt heruntergefahren.",
                "Der geplante Server-Stopp wurde abgebrochen."),
        RESTART("SERVER-NEUSTART", ChatFormatting.GOLD, "neu gestartet",
                "Der Server startet jetzt neu.",
                "Der geplante Server-Neustart wurde abgebrochen.");

        final String tag;
        final ChatFormatting tagColor;
        final String futureVerb;
        final String nowMessage;
        final String cancelledMessage;

        Action(String tag, ChatFormatting tagColor, String futureVerb, String nowMessage, String cancelledMessage) {
            this.tag = tag;
            this.tagColor = tagColor;
            this.futureVerb = futureVerb;
            this.nowMessage = nowMessage;
            this.cancelledMessage = cancelledMessage;
        }
    }

    private ServerControl() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        registerCommand(dispatcher, "stopserver", Permissions.COMMAND_STOPSERVER, Action.STOP);
        registerCommand(dispatcher, "restartserver", Permissions.COMMAND_RESTARTSERVER, Action.RESTART);
    }

    private static void registerCommand(CommandDispatcher<CommandSourceStack> dispatcher,
                                        String literal, String permission, Action action) {
        dispatcher.register(
                Commands.literal(literal)
                        .requires(PermissionManager.require(permission))
                        .executes(context -> start(context.getSource().getServer(), action, 0))
                        .then(Commands.literal("cancel")
                                .executes(context -> cancel(context.getSource())))
                        .then(Commands.argument("minuten", IntegerArgumentType.integer(0, MAX_MINUTES))
                                .executes(context -> start(
                                        context.getSource().getServer(),
                                        action,
                                        IntegerArgumentType.getInteger(context, "minuten"))))
        );
    }

    private static int start(MinecraftServer server, Action action, int minutes) {
        SCHEDULER.schedule(action, minutes,
                message -> broadcast(server, message),
                () -> server.halt(false));
        return 1;
    }

    private static int cancel(CommandSourceStack source) {
        MinecraftServer server = source.getServer();
        if (!SCHEDULER.cancel(message -> broadcast(server, message))) {
            source.sendFailure(Component.literal("Es ist aktuell kein Server-Stopp oder -Neustart geplant."));
            return 0;
        }
        return 1;
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        SCHEDULER.tick(message -> broadcast(server, message), () -> server.halt(false));
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        SCHEDULER.reset();
    }

    private static void broadcast(MinecraftServer server, Component message) {
        server.getPlayerList().broadcastSystemMessage(message, false);
    }

    static Component formatCountdown(Action action, int minutes) {
        String unit = minutes == 1 ? "Minute" : "Minuten";
        ChatFormatting timeColor = minutes <= 5 ? ChatFormatting.RED : ChatFormatting.GOLD;
        MutableComponent body = Component.empty()
                .append(Component.literal("Der Server wird in ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(minutes + " " + unit).withStyle(timeColor, ChatFormatting.BOLD))
                .append(Component.literal(" " + action.futureVerb + ".").withStyle(ChatFormatting.GRAY));
        return banner(action.tag, action.tagColor, body);
    }

    static Component formatNow(Action action) {
        return banner(action.tag, action.tagColor,
                Component.literal(action.nowMessage).withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
    }

    static Component formatCancelled(Action action) {
        return banner(action.tag, ChatFormatting.GREEN,
                Component.literal(action.cancelledMessage).withStyle(ChatFormatting.GREEN));
    }

    private static Component banner(String tag, ChatFormatting tagColor, Component body) {
        Component line = Component.literal(BORDER).withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.STRIKETHROUGH);
        return Component.empty()
                .append(line)
                .append("\n")
                .append(Component.literal(tag).withStyle(tagColor, ChatFormatting.BOLD))
                .append(Component.literal(" | ").withStyle(ChatFormatting.DARK_GRAY))
                .append(body)
                .append("\n")
                .append(line);
    }

    static final class Scheduler {
        static final long NANOS_PER_MINUTE = 60_000_000_000L;

        private final LongSupplier clock;
        private Action activeAction;
        private long deadlineNanos;
        private int lastAnnouncedMinute;

        Scheduler(LongSupplier clock) {
            this.clock = clock;
        }

        void schedule(Action action, int minutes, Consumer<Component> broadcaster, Runnable halt) {
            if (minutes <= 0) {
                activeAction = null;
                broadcaster.accept(formatNow(action));
                halt.run();
                return;
            }

            activeAction = action;
            deadlineNanos = clock.getAsLong() + (long) minutes * NANOS_PER_MINUTE;
            lastAnnouncedMinute = minutes;
            broadcaster.accept(formatCountdown(action, minutes));
        }

        void tick(Consumer<Component> broadcaster, Runnable halt) {
            if (activeAction == null) return;

            long remainingNanos = deadlineNanos - clock.getAsLong();
            if (remainingNanos <= 0) {
                Action action = activeAction;
                activeAction = null;
                broadcaster.accept(formatNow(action));
                halt.run();
                return;
            }

            int remainingMinutes = (int) ((remainingNanos + NANOS_PER_MINUTE - 1) / NANOS_PER_MINUTE);
            if (remainingMinutes < lastAnnouncedMinute) {
                lastAnnouncedMinute = remainingMinutes;
                if (shouldAnnounce(remainingMinutes)) {
                    broadcaster.accept(formatCountdown(activeAction, remainingMinutes));
                }
            }
        }

        boolean cancel(Consumer<Component> broadcaster) {
            if (activeAction == null) return false;
            Action action = activeAction;
            activeAction = null;
            broadcaster.accept(formatCancelled(action));
            return true;
        }

        void reset() {
            activeAction = null;
        }

        static boolean shouldAnnounce(int remainingMinutes) {
            return remainingMinutes > 0 && (remainingMinutes <= 5 || remainingMinutes % 5 == 0);
        }
    }
}
