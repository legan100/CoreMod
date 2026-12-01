package de.niconagel.coremod.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import de.niconagel.coremod.client.EigeneZeit;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hält die Client-Tageszeit während {@code tickTime()} konstant, solange {@link EigeneZeit} aktiv ist,
 * und initialisiert neu geladene {@link ClientLevel}-Instanzen direkt mit der gewünschten Client-Zeit.
 */
@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {

    @Inject(method = "<init>", at = @At("RETURN"))
    private void coremod$onInit(CallbackInfo ci) {
        EigeneZeit.onLevelChanged((ClientLevel) (Object) this);
    }

    @WrapOperation(
            method = "tickTime()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;setDayTime(J)V")
    )
    private void coremod$freezeClientDayTime(ClientLevel level, long dayTime, Operation<Void> original) {
        long delta = dayTime - level.getLevelData().getDayTime();
        long resolved = EigeneZeit.onClientTickTime(level.getDayTime(), delta);
        if (resolved == Long.MIN_VALUE) {
            original.call(level, dayTime);
        } else if (level.getDayTime() != resolved) {
            original.call(level, resolved);
        }
    }

    @ModifyVariable(method = "setDayTime(J)V", at = @At("HEAD"), argsOnly = true)
    private long coremod$overrideSetDayTime(long dayTime) {
        return EigeneZeit.onSetDayTime(dayTime);
    }
}
