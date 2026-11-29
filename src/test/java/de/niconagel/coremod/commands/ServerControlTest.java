package de.niconagel.coremod.commands;

import de.niconagel.coremod.api.Permissions;
import de.niconagel.coremod.commands.ServerControl.Action;
import de.niconagel.coremod.commands.ServerControl.Scheduler;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerControlTest {

    @Test
    void permissionNamesMatchCommandLiterals() {
        assertEquals("command.stopserver", Permissions.COMMAND_STOPSERVER);
        assertEquals("command.restartserver", Permissions.COMMAND_RESTARTSERVER);
    }

    @Test
    void immediateStopAndRestartBroadcastAndHaltAtOnce() {
        AtomicLong now = new AtomicLong(1_000_000L);
        Scheduler scheduler = new Scheduler(now::get);
        List<String> messages = new ArrayList<>();
        AtomicInteger halts = new AtomicInteger();

        scheduler.schedule(Action.STOP, 0, msg -> messages.add(msg.getString()), halts::incrementAndGet);
        assertEquals(1, halts.get());
        assertEquals(1, messages.size());
        assertTrue(messages.getFirst().contains("SERVER-STOPP"));
        assertTrue(messages.getFirst().contains("Der Server wird jetzt heruntergefahren."));

        messages.clear();
        scheduler.schedule(Action.RESTART, 0, msg -> messages.add(msg.getString()), halts::incrementAndGet);
        assertEquals(2, halts.get());
        assertEquals(1, messages.size());
        assertTrue(messages.getFirst().contains("SERVER-NEUSTART"));
        assertTrue(messages.getFirst().contains("Der Server startet jetzt neu."));
    }

    @Test
    void countdown15MinutesAnnouncesEvery5AndLast5EveryMinute() {
        AtomicLong now = new AtomicLong(0L);
        Scheduler scheduler = new Scheduler(now::get);
        List<String> messages = new ArrayList<>();
        AtomicBoolean halted = new AtomicBoolean();

        scheduler.schedule(Action.STOP, 15, msg -> messages.add(msg.getString()), () -> halted.set(true));
        assertFalse(halted.get());

        // 15 Minuten in 10-Sekunden-Schritten simulieren
        for (int sec = 10; sec <= 15 * 60; sec += 10) {
            now.set(sec * 1_000_000_000L);
            scheduler.tick(msg -> messages.add(msg.getString()), () -> halted.set(true));
        }

        assertTrue(halted.get());
        assertEquals(8, messages.size());
        assertTrue(messages.get(0).contains("15 Minuten heruntergefahren."));
        assertTrue(messages.get(1).contains("10 Minuten heruntergefahren."));
        assertTrue(messages.get(2).contains("5 Minuten heruntergefahren."));
        assertTrue(messages.get(3).contains("4 Minuten heruntergefahren."));
        assertTrue(messages.get(4).contains("3 Minuten heruntergefahren."));
        assertTrue(messages.get(5).contains("2 Minuten heruntergefahren."));
        assertTrue(messages.get(6).contains("1 Minute heruntergefahren."));
        assertTrue(messages.get(7).contains("Der Server wird jetzt heruntergefahren."));
    }

    @Test
    void restart12MinutesAnnouncesStart10AndLast5EveryMinute() {
        AtomicLong now = new AtomicLong(5_000_000_000L);
        Scheduler scheduler = new Scheduler(now::get);
        List<String> messages = new ArrayList<>();
        AtomicBoolean halted = new AtomicBoolean();

        scheduler.schedule(Action.RESTART, 12, msg -> messages.add(msg.getString()), () -> halted.set(true));

        for (int min = 1; min <= 12; min++) {
            now.addAndGet(Scheduler.NANOS_PER_MINUTE);
            scheduler.tick(msg -> messages.add(msg.getString()), () -> halted.set(true));
        }

        assertTrue(halted.get());
        assertEquals(8, messages.size());
        assertTrue(messages.get(0).contains("12 Minuten neu gestartet."));
        assertTrue(messages.get(1).contains("10 Minuten neu gestartet."));
        assertTrue(messages.get(2).contains("5 Minuten neu gestartet."));
        assertTrue(messages.get(3).contains("4 Minuten neu gestartet."));
        assertTrue(messages.get(4).contains("3 Minuten neu gestartet."));
        assertTrue(messages.get(5).contains("2 Minuten neu gestartet."));
        assertTrue(messages.get(6).contains("1 Minute neu gestartet."));
        assertTrue(messages.get(7).contains("Der Server startet jetzt neu."));
    }

    @Test
    void cancelAbortsCountdownAndOverwriteReplacesAction() {
        AtomicLong now = new AtomicLong(0L);
        Scheduler scheduler = new Scheduler(now::get);
        List<Component> messages = new ArrayList<>();
        AtomicBoolean halted = new AtomicBoolean();

        assertFalse(scheduler.cancel(messages::add));

        scheduler.schedule(Action.STOP, 10, messages::add, () -> halted.set(true));
        assertTrue(scheduler.cancel(messages::add));
        assertEquals(2, messages.size());
        assertTrue(messages.get(1).getString().contains("abgebrochen"));

        now.set(20 * Scheduler.NANOS_PER_MINUTE);
        scheduler.tick(messages::add, () -> halted.set(true));
        assertFalse(halted.get());
        assertEquals(2, messages.size());

        // Neu planen mit Restart überschreibt sauber
        messages.clear();
        scheduler.schedule(Action.STOP, 10, messages::add, () -> halted.set(true));
        scheduler.schedule(Action.RESTART, 2, messages::add, () -> halted.set(true));
        now.addAndGet(Scheduler.NANOS_PER_MINUTE);
        scheduler.tick(messages::add, () -> halted.set(true));
        assertFalse(halted.get());
        now.addAndGet(Scheduler.NANOS_PER_MINUTE);
        scheduler.tick(messages::add, () -> halted.set(true));
        assertTrue(halted.get());
        assertTrue(messages.getLast().getString().contains("Der Server startet jetzt neu."));
    }
}
