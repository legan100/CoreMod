package de.niconagel.coremod.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.math.Axis;
import de.niconagel.coremod.client.environment.ClientEnvironmentState;
import de.niconagel.coremod.client.environment.ClientRealSolarModel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Orients the sun, moon, and twilight horizon glow using real seasonal azimuth & elevation,
 * and replaces biome-driven precipitation with per-player real-world rain/snow/sleet.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {

    @Shadow
    private ClientLevel level;

    @WrapOperation(
            method = "renderSky(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;FLnet/minecraft/client/Camera;ZLjava/lang/Runnable;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;getRainLevel(F)F")
    )
    private float coremod$dimCelestialsInClouds(ClientLevel level, float partialTick, Operation<Float> original) {
        float rain = original.call(level, partialTick);
        if (ClientEnvironmentState.isRealWeatherActive(level)) {
            return Math.max(rain, ClientEnvironmentState.cloudCover() * 0.85f);
        }
        return rain;
    }

    @WrapOperation(
            method = "renderSky(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;FLnet/minecraft/client/Camera;ZLjava/lang/Runnable;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;getSunAngle(F)F")
    )
    private float coremod$overrideSunriseFlip(ClientLevel level, float partialTick, Operation<Float> original) {
        if (ClientEnvironmentState.isRealTimeMode(level)) {
            return 0.0f;
        }
        return original.call(level, partialTick);
    }

    @WrapOperation(
            method = "renderSky(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;FLnet/minecraft/client/Camera;ZLjava/lang/Runnable;)V",
            at = @At(value = "INVOKE", target = "Lcom/mojang/math/Axis;rotationDegrees(F)Lorg/joml/Quaternionf;", ordinal = 2)
    )
    private Quaternionf coremod$orientSunriseAzimuth(Axis axis, float degrees, Operation<Quaternionf> original) {
        if (ClientEnvironmentState.isRealTimeMode(this.level)) {
            ClientRealSolarModel.SolarState solar = ClientEnvironmentState.currentSolarState(this.level);
            return original.call(axis, (float) (solar.azimuthDeg() - 180.0));
        }
        return original.call(axis, degrees);
    }

    @WrapOperation(
            method = "renderSky(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;FLnet/minecraft/client/Camera;ZLjava/lang/Runnable;)V",
            at = @At(value = "INVOKE", target = "Lcom/mojang/math/Axis;rotationDegrees(F)Lorg/joml/Quaternionf;", ordinal = 3)
    )
    private Quaternionf coremod$orientSunAzimuth(Axis axis, float degrees, Operation<Quaternionf> original) {
        if (ClientEnvironmentState.isRealTimeMode(this.level)) {
            ClientRealSolarModel.SolarState solar = ClientEnvironmentState.currentSolarState(this.level);
            return original.call(axis, (float) -solar.azimuthDeg());
        }
        return original.call(axis, degrees);
    }

    @WrapOperation(
            method = "renderSky(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;FLnet/minecraft/client/Camera;ZLjava/lang/Runnable;)V",
            at = @At(value = "INVOKE", target = "Lcom/mojang/math/Axis;rotationDegrees(F)Lorg/joml/Quaternionf;", ordinal = 4)
    )
    private Quaternionf coremod$orientSunElevation(Axis axis, float degrees, Operation<Quaternionf> original) {
        if (ClientEnvironmentState.isRealTimeMode(this.level)) {
            ClientRealSolarModel.SolarState solar = ClientEnvironmentState.currentSolarState(this.level);
            return original.call(axis, (float) -(90.0 - solar.elevationDeg()));
        }
        return original.call(axis, degrees);
    }

    @WrapOperation(
            method = "renderSnowAndRain(Lnet/minecraft/client/renderer/LightTexture;FDDD)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/biome/Biome;hasPrecipitation()Z")
    )
    private boolean coremod$realHasPrecipitation(Biome biome, Operation<Boolean> original) {
        if (ClientEnvironmentState.isRealWeatherActive(this.level)) {
            return ClientEnvironmentState.hasPrecipitation();
        }
        return original.call(biome);
    }

    @WrapOperation(
            method = "renderSnowAndRain(Lnet/minecraft/client/renderer/LightTexture;FDDD)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/biome/Biome;getPrecipitationAt(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/biome/Biome$Precipitation;")
    )
    private Biome.Precipitation coremod$realRenderPrecipitation(Biome biome, BlockPos pos, Operation<Biome.Precipitation> original) {
        if (ClientEnvironmentState.isRealWeatherActive(this.level)) {
            return ClientEnvironmentState.precipitationAt(pos);
        }
        return original.call(biome, pos);
    }

    @WrapOperation(
            method = "tickRain(Lnet/minecraft/client/Camera;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/biome/Biome;getPrecipitationAt(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/biome/Biome$Precipitation;")
    )
    private Biome.Precipitation coremod$realTickPrecipitation(Biome biome, BlockPos pos, Operation<Biome.Precipitation> original) {
        if (ClientEnvironmentState.isRealWeatherActive(this.level)) {
            return ClientEnvironmentState.precipitationAt(pos);
        }
        return original.call(biome, pos);
    }
}
