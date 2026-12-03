package de.niconagel.coremod.client.environment;

import com.mojang.blaze3d.platform.NativeImage;
import de.niconagel.coremod.client.CoremodClient;
import de.niconagel.coremod.client.MainMenuClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.material.FogType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.joml.Vector3f;

/**
 * Handles client tick interpolation, realistic dark-night lightmap generation,
 * and night/weather fog distance and color via NeoForge viewport events.
 */
@EventBusSubscriber(modid = CoremodClient.MOD_ID, value = Dist.CLIENT)
public final class ClientEnvironmentRenderer {

    private ClientEnvironmentRenderer() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.level != null) {
            ClientEnvironmentState.tick(mc.level);
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientEnvironmentState.reset();
    }

    @SubscribeEvent
    public static void onRenderFog(ViewportEvent.RenderFog event) {
        if (event.getType() != FogType.NONE) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (!ClientEnvironmentState.isActive(level) || MainMenuClient.isMenuActive()) {
            return;
        }
        if (event.getCamera().getEntity() instanceof LivingEntity living
                && (living.hasEffect(MobEffects.BLINDNESS) || living.hasEffect(MobEffects.DARKNESS))) {
            return;
        }
        if (mc.player != null && mc.player.hasEffect(MobEffects.NIGHT_VISION)) {
            return;
        }

        ClientRealSolarModel.SolarState solar = ClientEnvironmentState.currentSolarState(level);
        float cloudCover = ClientEnvironmentState.cloudCover();
        float rain = ClientEnvironmentState.rainLevel();
        float thunder = ClientEnvironmentState.thunderLevel();
        float fogDensity = ClientEnvironmentState.fogDensity();
        float skyDarken = ClientRealSolarModel.computeSkyDarken(solar, cloudCover, rain, thunder);

        float[] planes = ClientRealSolarModel.computeFogPlanes(
                event.getNearPlaneDistance(),
                event.getFarPlaneDistance(),
                skyDarken,
                cloudCover,
                rain,
                fogDensity,
                solar.lunarIllumination()
        );

        float targetNear = event.getMode() == net.minecraft.client.renderer.FogRenderer.FogMode.FOG_SKY ? 0.0f : planes[0];
        if (planes[1] < event.getFarPlaneDistance() - 0.5f || targetNear < event.getNearPlaneDistance() - 0.5f) {
            event.setNearPlaneDistance(targetNear);
            event.setFarPlaneDistance(planes[1]);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onComputeFogColor(ViewportEvent.ComputeFogColor event) {
        if (event.getCamera().getFluidInCamera() != FogType.NONE) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (!ClientEnvironmentState.isActive(level) || MainMenuClient.isMenuActive()) {
            return;
        }
        if (mc.player != null && mc.player.hasEffect(MobEffects.NIGHT_VISION)) {
            return;
        }

        ClientRealSolarModel.SolarState solar = ClientEnvironmentState.currentSolarState(level);
        float cloudCover = ClientEnvironmentState.cloudCover();
        float rain = ClientEnvironmentState.rainLevel();
        float thunder = ClientEnvironmentState.thunderLevel();
        float skyDarken = ClientRealSolarModel.computeSkyDarken(solar, cloudCover, rain, thunder);

        // Scale horizon fog darkness with real solar elevation so full night horizon disappears into darkness
        float brightness = Mth.clamp((skyDarken - 0.002f) / 0.28f, 0.004f, 1.0f);
        float r = event.getRed();
        float g = event.getGreen();
        float b = event.getBlue();

        float nightMask = Mth.clamp((0.12f - skyDarken) / 0.11f, 0.0f, 1.0f);
        if (nightMask > 0.0f) {
            float moonGlow = (float) (0.010 * solar.lunarIllumination() * (1.0f - cloudCover * 0.75f));
            float darkR = 0.003f + moonGlow * 0.55f;
            float darkG = 0.004f + moonGlow * 0.65f;
            float darkB = 0.009f + moonGlow;
            r = Mth.lerp(nightMask, r, Math.min(r, darkR + r * brightness * 0.15f));
            g = Mth.lerp(nightMask, g, Math.min(g, darkG + g * brightness * 0.15f));
            b = Mth.lerp(nightMask, b, Math.min(b, darkB + b * brightness * 0.15f));
        }

        float fogDensity = ClientEnvironmentState.fogDensity();
        if (fogDensity > 0.01f) {
            float luma = r * 0.3f + g * 0.59f + b * 0.11f;
            float mistGray = Math.max(luma, 0.006f * (0.25f + brightness));
            r = Mth.lerp(fogDensity * 0.65f, r, mistGray);
            g = Mth.lerp(fogDensity * 0.65f, g, mistGray);
            b = Mth.lerp(fogDensity * 0.65f, b, mistGray * 1.04f);
        }

        event.setRed(Math.clamp(r, 0.0f, 1.0f));
        event.setGreen(Math.clamp(g, 0.0f, 1.0f));
        event.setBlue(Math.clamp(b, 0.0f, 1.0f));
    }

    /**
     * Generates the 16x16 lightmap using realistic solar sky darkening, no artificial +0.05/+0.04 night glow floor,
     * dampened night gamma, and full-contrast artificial block light.
     */
    public static void updateRealisticLightTexture(
            Minecraft minecraft,
            GameRenderer renderer,
            DynamicTexture lightTexture,
            NativeImage lightPixels,
            float blockLightRedFlicker,
            float darknessScale,
            float darknessEffectScale,
            float partialTicks
    ) {
        ClientLevel level = minecraft.level;
        if (level == null || minecraft.player == null || level.effects().skyType() != DimensionSpecialEffects.SkyType.NORMAL) {
            return;
        }

        ClientRealSolarModel.SolarState solar = ClientEnvironmentState.currentSolarState(level);
        float skyDarken = ClientRealSolarModel.computeSkyDarken(
                solar,
                ClientEnvironmentState.cloudCover(),
                ClientEnvironmentState.rainLevel(),
                ClientEnvironmentState.thunderLevel()
        );

        float skyScale = level.getSkyFlashTime() > 0 ? 1.0f : skyDarken;

        float waterVision = minecraft.player.getWaterVision();
        float nightVision = 0.0f;
        if (minecraft.player.hasEffect(MobEffects.NIGHT_VISION)) {
            nightVision = GameRenderer.getNightVisionScale(minecraft.player, partialTicks);
        } else if (waterVision > 0.0f && minecraft.player.hasEffect(MobEffects.CONDUIT_POWER)) {
            nightVision = waterVision;
        }

        Vector3f skyTint = new Vector3f();
        ClientRealSolarModel.skyLightTint(solar.elevationDeg(), solar.lunarIllumination(), skyTint);
        float blockFlicker = blockLightRedFlicker + 1.5f;
        float ambientFloor = ClientRealSolarModel.ambientFloor(skyDarken);
        float userGamma = minecraft.options.gamma().get().floatValue();
        float effectiveGamma = ClientRealSolarModel.effectiveGamma(userGamma, skyDarken);
        float gammaAmount = Math.max(0.0f, effectiveGamma - darknessEffectScale);
        float darkenWorld = renderer.getDarkenWorldAmount(partialTicks);

        Vector3f pixel = new Vector3f();
        Vector3f skyContrib = new Vector3f();
        Vector3f ambientVec = new Vector3f(0.75f, 0.75f, 0.75f);

        for (int skyIdx = 0; skyIdx < 16; skyIdx++) {
            for (int blockIdx = 0; blockIdx < 16; blockIdx++) {
                float skyBright = LightTexture.getBrightness(level.dimensionType(), skyIdx) * skyScale;
                float blockBright = LightTexture.getBrightness(level.dimensionType(), blockIdx) * blockFlicker;
                float blockG = blockBright * ((blockBright * 0.6f + 0.4f) * 0.6f + 0.4f);
                float blockB = blockBright * (blockBright * blockBright * 0.6f + 0.4f);
                pixel.set(blockBright, blockG, blockB);

                skyContrib.set(skyTint).mul(skyBright);
                pixel.add(skyContrib);
                pixel.lerp(ambientVec, ambientFloor);

                if (darkenWorld > 0.0f) {
                    Vector3f bossDark = new Vector3f(pixel).mul(0.7f, 0.6f, 0.6f);
                    pixel.lerp(bossDark, darkenWorld);
                }

                level.effects().adjustLightmapColors(level, partialTicks, skyDarken, blockFlicker, skyBright, blockIdx, skyIdx, pixel);

                if (nightVision > 0.0f) {
                    float maxChan = Math.max(pixel.x(), Math.max(pixel.y(), pixel.z()));
                    if (maxChan < 1.0f && maxChan > 0.0f) {
                        Vector3f boosted = new Vector3f(pixel).mul(1.0f / maxChan);
                        pixel.lerp(boosted, nightVision);
                    }
                }

                if (darknessScale > 0.0f) {
                    pixel.add(-darknessScale, -darknessScale, -darknessScale);
                }
                clampColor(pixel);

                Vector3f gammaCurved = new Vector3f(notGamma(pixel.x), notGamma(pixel.y), notGamma(pixel.z));
                pixel.lerp(gammaCurved, gammaAmount);
                pixel.lerp(ambientVec, ambientFloor);
                clampColor(pixel);

                pixel.mul(255.0f);
                int r = (int) pixel.x();
                int g = (int) pixel.y();
                int b = (int) pixel.z();
                lightPixels.setPixelRGBA(blockIdx, skyIdx, 0xFF000000 | b << 16 | g << 8 | r);
            }
        }

        lightTexture.upload();
    }

    private static void clampColor(Vector3f color) {
        color.set(Mth.clamp(color.x, 0.0f, 1.0f), Mth.clamp(color.y, 0.0f, 1.0f), Mth.clamp(color.z, 0.0f, 1.0f));
    }

    private static float notGamma(float value) {
        float f = 1.0f - value;
        return 1.0f - f * f * f * f;
    }
}
