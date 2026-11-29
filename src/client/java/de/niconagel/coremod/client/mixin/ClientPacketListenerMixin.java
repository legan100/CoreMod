package de.niconagel.coremod.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import de.niconagel.coremod.client.EigeneZeit;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Fängt eingehende Zeit-Pakete vom Server ab, sodass {@link ClientLevel#setDayTime(long)} bei aktiver
 * Client-Zeit niemals kurzzeitig auf die Serverzeit springt (verhindert Flackern zwischen Frames).
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {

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
}
