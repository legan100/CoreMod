package de.niconagel.coremod.client.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import de.niconagel.coremod.client.environment.ClientEnvironmentRenderer;
import de.niconagel.coremod.client.environment.ClientEnvironmentState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces Vanilla's bright-night lightmap floor with realistic solar/lunar lightmap curves
 * while preserving block lighting, night vision, darkness effect, and lightning flashes.
 */
@Mixin(LightTexture.class)
public abstract class LightTextureMixin {

    @Shadow
    @Final
    private DynamicTexture lightTexture;

    @Shadow
    @Final
    private NativeImage lightPixels;

    @Shadow
    private boolean updateLightTexture;

    @Shadow
    private float blockLightRedFlicker;

    @Shadow
    @Final
    private GameRenderer renderer;

    @Shadow
    @Final
    private Minecraft minecraft;

    @Invoker("getDarknessGamma")
    protected abstract float coremod$getDarknessGamma(float partialTick);

    @Invoker("calculateDarknessScale")
    protected abstract float coremod$calculateDarknessScale(LivingEntity entity, float gamma, float partialTick);

    @Inject(method = "updateLightTexture(F)V", at = @At("HEAD"), cancellable = true)
    private void coremod$realisticLightTexture(float partialTicks, CallbackInfo ci) {
        if (!this.updateLightTexture) {
            return;
        }
        ClientLevel level = this.minecraft.level;
        if (!ClientEnvironmentState.isActive(level)
                || level.effects().skyType() != DimensionSpecialEffects.SkyType.NORMAL
                || level.effects().forceBrightLightmap()) {
            return;
        }

        this.updateLightTexture = false;
        this.minecraft.getProfiler().push("lightTex");
        float effectScale = this.minecraft.options.darknessEffectScale().get().floatValue();
        float darknessGamma = this.coremod$getDarknessGamma(partialTicks) * effectScale;
        float darknessScale = this.coremod$calculateDarknessScale(this.minecraft.player, darknessGamma, partialTicks) * effectScale;

        ClientEnvironmentRenderer.updateRealisticLightTexture(
                this.minecraft,
                this.renderer,
                this.lightTexture,
                this.lightPixels,
                this.blockLightRedFlicker,
                darknessScale,
                darknessGamma,
                partialTicks
        );
        this.minecraft.getProfiler().pop();
        ci.cancel();
    }
}
