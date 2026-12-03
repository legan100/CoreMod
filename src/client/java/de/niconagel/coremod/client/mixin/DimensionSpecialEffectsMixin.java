package de.niconagel.coremod.client.mixin;

import de.niconagel.coremod.client.MainMenuClient;
import de.niconagel.coremod.client.environment.ClientEnvironmentState;
import de.niconagel.coremod.client.environment.ClientRealSolarModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Aligns twilight & sunrise/sunset horizon glow with real solar elevation and weather attenuation.
 */
@Mixin(DimensionSpecialEffects.class)
public abstract class DimensionSpecialEffectsMixin {

    @Shadow
    @Final
    private float[] sunriseCol;

    @Inject(method = "getSunriseColor(FF)[F", at = @At("HEAD"), cancellable = true)
    private void coremod$realisticSunriseColor(float timeOfDay, float partialTicks, CallbackInfoReturnable<float[]> cir) {
        DimensionSpecialEffects self = (DimensionSpecialEffects) (Object) this;
        if (self.skyType() != DimensionSpecialEffects.SkyType.NORMAL) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc != null ? mc.level : null;
        if (!ClientEnvironmentState.isActive(level) || MainMenuClient.isMenuActive()) {
            return;
        }
        ClientRealSolarModel.SolarState solar = ClientEnvironmentState.currentSolarState(level);
        float[] computed = ClientRealSolarModel.computeSunriseColor(
                solar.elevationDeg(),
                ClientEnvironmentState.cloudCover(),
                ClientEnvironmentState.rainLevel()
        );
        if (computed == null) {
            cir.setReturnValue(null);
            return;
        }
        System.arraycopy(computed, 0, this.sunriseCol, 0, 4);
        cir.setReturnValue(this.sunriseCol);
    }
}
