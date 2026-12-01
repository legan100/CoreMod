package de.niconagel.coremod.client;

import com.mojang.authlib.exceptions.AuthenticationException;
import com.mojang.authlib.exceptions.AuthenticationUnavailableException;
import com.mojang.authlib.exceptions.ForcedUsernameChangeException;
import com.mojang.authlib.exceptions.InsufficientPrivilegesException;
import com.mojang.authlib.exceptions.InvalidCredentialsException;
import com.mojang.authlib.exceptions.MinecraftClientException;
import com.mojang.authlib.exceptions.MinecraftClientHttpException;
import com.mojang.authlib.exceptions.UserBannedException;
import com.mojang.authlib.minecraft.MinecraftSessionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Wiederholt Mojangs {@code joinServer}-Aufruf bei vorübergehenden Störungen (z.B. Azure-Front-Door-503 als HTML)
 * und wandelt rohe HTML-Antworten in {@link AuthenticationUnavailableException} um, damit im Client keine rohe
 * Fehlerseite im Trennungsbildschirm landet.
 */
public final class MojangAuth {

    private static final Logger LOGGER = LoggerFactory.getLogger(MojangAuth.class);
    private static final long[] RETRY_DELAYS_MS = {500, 1000, 1500};

    private MojangAuth() {
    }

    @FunctionalInterface
    public interface JoinCall {
        void join(UUID profileId, String accessToken, String serverId) throws AuthenticationException;
    }

    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    public static void joinServer(MinecraftSessionService service, UUID profileId, String accessToken, String serverId,
                                  BooleanSupplier shouldContinue) throws AuthenticationException {
        joinServer(service::joinServer, profileId, accessToken, serverId, shouldContinue, Thread::sleep);
    }

    public static void joinServer(JoinCall call, UUID profileId, String accessToken, String serverId,
                                  BooleanSupplier shouldContinue) throws AuthenticationException {
        joinServer(call, profileId, accessToken, serverId, shouldContinue, Thread::sleep);
    }

    static void joinServer(JoinCall call, UUID profileId, String accessToken, String serverId,
                           BooleanSupplier shouldContinue, Sleeper sleeper) throws AuthenticationException {
        AuthenticationException last = null;
        for (int attempt = 0; attempt <= RETRY_DELAYS_MS.length; attempt++) {
            try {
                call.join(profileId, accessToken, serverId);
                return;
            } catch (AuthenticationException e) {
                if (!isTransient(e)) throw e;
                last = e;
                if (attempt == RETRY_DELAYS_MS.length || !shouldContinue.getAsBoolean()) break;
                LOGGER.warn("[CoreMod] Mojang-Sitzungsserver nicht erreichbar (Versuch {}/{}), versuche erneut",
                        attempt + 1, RETRY_DELAYS_MS.length + 1);
                try {
                    sleeper.sleep(RETRY_DELAYS_MS[attempt]);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        throw toUnavailable(last);
    }

    static boolean isTransient(AuthenticationException e) {
        if (e instanceof AuthenticationUnavailableException) return true;
        if (e instanceof InvalidCredentialsException
                || e instanceof InsufficientPrivilegesException
                || e instanceof ForcedUsernameChangeException
                || e instanceof UserBannedException) {
            return false;
        }
        if (e.getCause() instanceof MinecraftClientException mce) {
            if (mce.getType() == MinecraftClientException.ErrorType.JSON_ERROR
                    || mce.getType() == MinecraftClientException.ErrorType.SERVICE_UNAVAILABLE) {
                return true;
            }
            if (mce instanceof MinecraftClientHttpException http) {
                int status = http.getStatus();
                return status == 429 || status >= 500;
            }
        }
        String message = e.getMessage();
        if (message == null) return false;
        String lower = message.toLowerCase(Locale.ROOT);
        return lower.contains("<html") || lower.contains("<!doctype") || lower.contains("service unavailable");
    }

    private static AuthenticationUnavailableException toUnavailable(AuthenticationException last) {
        if (last instanceof AuthenticationUnavailableException unavailable) return unavailable;
        return new AuthenticationUnavailableException("Mojang session server unavailable", last);
    }
}
