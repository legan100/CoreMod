package de.niconagel.coremod.mixin;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import de.niconagel.coremod.utils.DisconnectMessages;
import de.niconagel.coremod.utils.PermissionCache;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.server.players.UserWhiteListEntry;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/** Kicks beim Einloggen, z.B. "nicht auf der Whitelist"; wer auf trainOS registriert ist, kommt automatisch auf die Whitelist. */
@Mixin(ServerLoginPacketListenerImpl.class)
public abstract class ServerLoginPacketListenerImplMixin {

    @Unique
    private static final Logger coremod$LOGGER = LogUtils.getLogger();

    @Shadow
    @Final
    MinecraftServer server;

    @ModifyVariable(method = "disconnect(Lnet/minecraft/network/chat/Component;)V", at = @At("HEAD"), argsOnly = true)
    private Component coremod$replaceMessage(Component reason) {
        // Ein Fehler hier darf den Kick nicht verhindern
        try {
            return DisconnectMessages.replace(reason);
        } catch (Throwable e) {
            return reason;
        }
    }

    /**
     * Läuft nach der Mojang-Anmeldung im Authenticator-Thread, vor der Whitelist-Prüfung im nächsten Tick:
     * die trainOS-Abfrage blockiert hier nicht den Server. Registriert = trainOS kennt die UUID (HTTP 200).
     */
    @Inject(method = "startClientVerification(Lcom/mojang/authlib/GameProfile;)V", at = @At("HEAD"))
    private void coremod$autoWhitelist(GameProfile profile, CallbackInfo ci) {
        PlayerList players = server.getPlayerList();
        if (profile.getId() == null || !players.isUsingWhitelist()) return;
        try {
            if (server.submit(() -> players.isWhiteListed(profile)).get(10, TimeUnit.SECONDS)) return;
            try {
                PermissionCache.load(profile.getId());
            } catch (IOException noUuid) {
                // Nicht jeder trainOS-Account hat eine UUID; der Name ist hier von Mojang bestätigt
                PermissionCache.load(null, profile.getName());
            }
            // Liste gehört dem Server-Thread; warten, damit der Eintrag vor der Prüfung steht
            server.submit(() -> players.getWhiteList().add(new UserWhiteListEntry(profile))).get(10, TimeUnit.SECONDS);
            coremod$LOGGER.info("[CoreMod] {} ist auf trainOS registriert und steht jetzt auf der Whitelist", profile.getName());
        } catch (Exception e) {
            coremod$LOGGER.info("[CoreMod] {} nicht automatisch auf die Whitelist gesetzt: {}", profile.getName(), e.toString());
        }
    }
}
