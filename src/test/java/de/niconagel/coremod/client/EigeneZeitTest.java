package de.niconagel.coremod.client;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EigeneZeitTest {

    @BeforeEach
    void reset() {
        EigeneZeit.resetServerTime();
    }

    @Test
    void targetDayTimePreservesServerDayEvenWhenDaylightCycleIsDisabled() {
        assertEquals(48000L + 6000L, EigeneZeit.targetDayTime(48000L + 18500L, 6000L));
        assertEquals(48000L + 6000L, EigeneZeit.targetDayTime(-(48000L + 18500L), 6000L));
    }

    @Test
    void serverTimePacketsNeverExposeServerTimeWhileCustomTimeIsActive() {
        // Custom client time (12:00 = 6000) while server is on day 3 at night (18000)
        long resolved = EigeneZeit.resolveServerTimePacket(72000L + 18000L, 6000L);
        assertEquals(72000L + 6000L, resolved);

        // Switching back to Server Time (-1) passes server time through
        long serverResolved = EigeneZeit.resolveServerTimePacket(72000L + 18050L, -1L);
        assertEquals(72000L + 18050L, serverResolved);
    }

    @Test
    void clientTickTimeFreezesCustomTimeWithoutAdvancingIt() {
        EigeneZeit.resolveServerTimePacket(24000L + 15000L, 6000L);

        // Vanilla tickTime() tries to advance by 1 tick, but custom time stays at 6000 on the same day
        assertEquals(24000L + 6000L, EigeneZeit.resolveClientTickTime(24000L + 6000L, 1L, 6000L));

        // When Server Time (-1) is active, vanilla tickTime() runs untouched
        assertEquals(Long.MIN_VALUE, EigeneZeit.resolveClientTickTime(24000L + 15001L, 1L, -1L));
    }

    @Test
    void directSetDayTimeAlwaysResolvesToCustomTimeWhileActive() {
        EigeneZeit.resolveServerTimePacket(72000L + 18000L, 6000L);

        // Any external setDayTime call (e.g. another mod or packet) stays on custom time + server day
        assertEquals(72000L + 6000L, EigeneZeit.resolveSetDayTime(72000L + 18020L, 6000L));
        assertEquals(72000L + 6000L, EigeneZeit.resolveSetDayTime(-(72000L + 18020L), 6000L));

        // When Server Time (-1) is active, setDayTime passes the input through unchanged
        assertEquals(72000L + 18020L, EigeneZeit.resolveSetDayTime(72000L + 18020L, -1L));
    }
}
