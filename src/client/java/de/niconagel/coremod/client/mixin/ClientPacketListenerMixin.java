package de.niconagel.coremod.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import de.niconagel.coremod.client.EigeneZeit;
import de.niconagel.coremod.client.environment.ClientEnvironmentState;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fängt eingehende Zeit-Pakete und globale Vanilla-Wetterpakete vom Server ab, sodass
 * eigene Client-Zeit und positionsabhängiges Echtzeit-Wetter sauber ohne Flackern wirken.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {

    @Shadow
    private ClientLevel level;

    @WrapOperation(
            method = "handleSetTime(Lnet/minecraft/network/protocol/game/ClientboundSetTimePacket;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;setDayTime(J)V")
    )
    private void coremod$interceptServerTime(ClientLevel level, long dayTime, Operation<Void> original) {
        long resolved = EigeneZeit.onServerTimePacket(dayTime);
        if (resolved == dayTime || level.getDayTime() != resolved) {
            original.call(level, resolved);
        }
    }

    @Inject(method = "handleGameEvent(Lnet/minecraft/network/protocol/game/ClientboundGameEventPacket;)V", at = @At("HEAD"), cancellable = true)
    private void coremod$ignoreVanillaWeatherEvents(ClientboundGameEventPacket packet, CallbackInfo ci) {
        if (!ClientEnvironmentState.isRealWeatherActive(this.level)) {
            return;
        }
        ClientboundGameEventPacket.Type event = packet.getEvent();
        if (event == ClientboundGameEventPacket.START_RAINING
                || event == ClientboundGameEventPacket.STOP_RAINING
                || event == ClientboundGameEventPacket.RAIN_LEVEL_CHANGE
                || event == ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE) {
            ci.cancel();
        }
    }
}
