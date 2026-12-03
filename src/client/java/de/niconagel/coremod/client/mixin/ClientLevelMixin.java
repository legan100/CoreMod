package de.niconagel.coremod.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import de.niconagel.coremod.client.EigeneZeit;
import de.niconagel.coremod.client.environment.ClientEnvironmentState;
import de.niconagel.coremod.client.environment.ClientRealSolarModel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.CubicSampler;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hält die Client-Tageszeit während {@code tickTime()} konstant, solange {@link EigeneZeit} aktiv ist,
 * und steuert realistische Himmelshelligkeit, Himmels-/Wolkenfarben und Sterne nach Sonnenstand & Wetter.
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

    @Inject(method = "getSkyDarken(F)F", at = @At("HEAD"), cancellable = true)
    private void coremod$realisticSkyDarken(float partialTick, CallbackInfoReturnable<Float> cir) {
        ClientLevel self = (ClientLevel) (Object) this;
        if (!ClientEnvironmentState.isActive(self)) {
            return;
        }
        ClientRealSolarModel.SolarState solar = ClientEnvironmentState.currentSolarState(self);
        float darken = ClientRealSolarModel.computeSkyDarken(
                solar,
                ClientEnvironmentState.cloudCover(),
                ClientEnvironmentState.rainLevel(),
                ClientEnvironmentState.thunderLevel()
        );
        cir.setReturnValue(darken);
    }

    @Inject(method = "getSkyColor(Lnet/minecraft/world/phys/Vec3;F)Lnet/minecraft/world/phys/Vec3;", at = @At("HEAD"), cancellable = true)
    private void coremod$realisticSkyColor(Vec3 pos, float partialTick, CallbackInfoReturnable<Vec3> cir) {
        ClientLevel self = (ClientLevel) (Object) this;
        if (!ClientEnvironmentState.isActive(self)) {
            return;
        }
        Vec3 samplePos = pos.subtract(2.0, 2.0, 2.0).scale(0.25);
        BiomeManager biomeManager = self.getBiomeManager();
        Vec3 biomeSky = CubicSampler.gaussianSampleVec3(
                samplePos,
                (bx, by, bz) -> Vec3.fromRGB24(biomeManager.getNoiseBiomeAtQuart(bx, by, bz).value().getSkyColor())
        );

        ClientRealSolarModel.SolarState solar = ClientEnvironmentState.currentSolarState(self);
        Vec3 sky = ClientRealSolarModel.computeSkyColor(
                solar,
                biomeSky,
                ClientEnvironmentState.cloudCover(),
                ClientEnvironmentState.rainLevel(),
                ClientEnvironmentState.thunderLevel()
        );

        int flashTime = self.getSkyFlashTime();
        if (flashTime > 0) {
            float flash = Math.min(1.0f, flashTime - partialTick) * 0.45f;
            sky = new Vec3(
                    sky.x * (1.0 - flash) + 0.8 * flash,
                    sky.y * (1.0 - flash) + 0.8 * flash,
                    sky.z * (1.0 - flash) + 1.0 * flash
            );
        }
        cir.setReturnValue(sky);
    }

    @Inject(method = "getCloudColor(F)Lnet/minecraft/world/phys/Vec3;", at = @At("HEAD"), cancellable = true)
    private void coremod$realisticCloudColor(float partialTick, CallbackInfoReturnable<Vec3> cir) {
        ClientLevel self = (ClientLevel) (Object) this;
        if (!ClientEnvironmentState.isActive(self)) {
            return;
        }
        ClientRealSolarModel.SolarState solar = ClientEnvironmentState.currentSolarState(self);
        cir.setReturnValue(ClientRealSolarModel.computeCloudColor(
                solar,
                ClientEnvironmentState.cloudCover(),
                ClientEnvironmentState.rainLevel(),
                ClientEnvironmentState.thunderLevel()
        ));
    }

    @Inject(method = "getStarBrightness(F)F", at = @At("HEAD"), cancellable = true)
    private void coremod$realisticStarBrightness(float partialTick, CallbackInfoReturnable<Float> cir) {
        ClientLevel self = (ClientLevel) (Object) this;
        if (!ClientEnvironmentState.isActive(self)) {
            return;
        }
        ClientRealSolarModel.SolarState solar = ClientEnvironmentState.currentSolarState(self);
        cir.setReturnValue(ClientRealSolarModel.computeStarBrightness(
                solar,
                ClientEnvironmentState.cloudCover(),
                ClientEnvironmentState.rainLevel()
        ));
    }
}
