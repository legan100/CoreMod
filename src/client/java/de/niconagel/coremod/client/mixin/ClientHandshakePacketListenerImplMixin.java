package de.niconagel.coremod.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.authlib.exceptions.AuthenticationException;
import com.mojang.authlib.minecraft.MinecraftSessionService;
import de.niconagel.coremod.client.MojangAuth;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.UUID;

/**
 * Wiederholt {@code joinServer} bei vorübergehenden Mojang-/Azure-503-Störungen und verhindert, dass rohe HTML-Fehlerseiten
 * im Trennungsbildschirm angezeigt werden.
 */
@Mixin(ClientHandshakePacketListenerImpl.class)
public abstract class ClientHandshakePacketListenerImplMixin {

    @Shadow
    @Final
    private Connection connection;

    @WrapOperation(
            method = "authenticateServer(Ljava/lang/String;)Lnet/minecraft/network/chat/Component;",
            at = @At(value = "INVOKE", target = "Lcom/mojang/authlib/minecraft/MinecraftSessionService;joinServer(Ljava/util/UUID;Ljava/lang/String;Ljava/lang/String;)V")
    )
    private void coremod$retryJoinServer(MinecraftSessionService service, UUID profileId, String accessToken, String serverId,
                                         Operation<Void> original) throws AuthenticationException {
        MojangAuth.joinServer((pid, token, sid) -> original.call(service, pid, token, sid),
                profileId, accessToken, serverId, connection::isConnected);
    }
}
