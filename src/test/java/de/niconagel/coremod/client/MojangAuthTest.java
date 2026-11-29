package de.niconagel.coremod.client;

import com.mojang.authlib.exceptions.AuthenticationException;
import com.mojang.authlib.exceptions.AuthenticationUnavailableException;
import com.mojang.authlib.exceptions.InvalidCredentialsException;
import com.mojang.authlib.exceptions.MinecraftClientException;
import com.mojang.authlib.exceptions.MinecraftClientHttpException;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MojangAuthTest {

    private static final UUID PROFILE = UUID.randomUUID();
    private static final String HTML_503 = "<!DOCTYPE html><html><head><title>Service unavailable</title></head></html>";

    @Test
    void wiederholtHtml503UndGelingt() throws AuthenticationException {
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger sleeps = new AtomicInteger();
        MojangAuth.joinServer((id, token, serverId) -> {
            if (calls.incrementAndGet() < 3) {
                throw new MinecraftClientException(
                        MinecraftClientException.ErrorType.JSON_ERROR,
                        "Failed to read value " + HTML_503,
                        null
                ).toAuthenticationException();
            }
        }, PROFILE, "tok", "srv", () -> true, ms -> sleeps.incrementAndGet());

        assertEquals(3, calls.get());
        assertEquals(2, sleeps.get());
    }

    @Test
    void wandeltDauerhaftesHtml503InUnavailableUm() {
        AtomicInteger calls = new AtomicInteger();
        AuthenticationException thrown = assertThrows(AuthenticationException.class, () ->
                MojangAuth.joinServer((id, token, serverId) -> {
                    calls.incrementAndGet();
                    throw new MinecraftClientException(
                            MinecraftClientException.ErrorType.JSON_ERROR,
                            "Failed to read value " + HTML_503,
                            null
                    ).toAuthenticationException();
                }, PROFILE, "tok", "srv", () -> true, ms -> {}));

        assertInstanceOf(AuthenticationUnavailableException.class, thrown);
        assertEquals(4, calls.get());
    }

    @Test
    void brichtBeiEchtenAccountFehlernSofortAb() {
        AtomicInteger calls = new AtomicInteger();
        assertThrows(InvalidCredentialsException.class, () ->
                MojangAuth.joinServer((id, token, serverId) -> {
                    calls.incrementAndGet();
                    throw new InvalidCredentialsException("Invalid token");
                }, PROFILE, "tok", "srv", () -> true, ms -> {}));

        assertEquals(1, calls.get());
    }

    @Test
    void brichtWiederholungBeiGeschlossenerVerbindungAb() {
        AtomicInteger calls = new AtomicInteger();
        assertThrows(AuthenticationUnavailableException.class, () ->
                MojangAuth.joinServer((id, token, serverId) -> {
                    calls.incrementAndGet();
                    throw new AuthenticationUnavailableException("down");
                }, PROFILE, "tok", "srv", () -> false, ms -> {}));

        assertEquals(1, calls.get());
    }

    @Test
    void erkenntVoruebergehendeFehler() {
        assertTrue(MojangAuth.isTransient(new AuthenticationUnavailableException("down")));
        assertTrue(MojangAuth.isTransient(new MinecraftClientHttpException(429).toAuthenticationException()));
        assertTrue(MojangAuth.isTransient(new AuthenticationException(HTML_503)));
        assertFalse(MojangAuth.isTransient(new InvalidCredentialsException("bad")));
        assertFalse(MojangAuth.isTransient(new MinecraftClientHttpException(400).toAuthenticationException()));
    }
}
