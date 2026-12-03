package de.niconagel.coremod.mixin;

import de.niconagel.coremod.environment.WeatherConfig;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.ServerLevelData;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Suppresses Vanilla's global weather cycle broadcasts when per-player real-world weather is enabled,
 * preventing global rain/thunder packets and server-side lightning/snow griefing.
 */
@Mixin(ServerLevel.class)
public abstract class ServerLevelMixin {

    @Shadow
    @Final
    private ServerLevelData serverLevelData;

    @Inject(method = "advanceWeatherCycle()V", at = @At("HEAD"), cancellable = true)
    private void coremod$suppressVanillaWeather(CallbackInfo ci) {
        WeatherConfig.Config config = WeatherConfig.get();
        if (!config.enabled() || !config.suppressVanillaWeather()) {
            return;
        }
        ServerLevel self = (ServerLevel) (Object) this;
        if (this.serverLevelData.isRaining()) {
            this.serverLevelData.setRaining(false);
        }
        if (this.serverLevelData.isThundering()) {
            this.serverLevelData.setThundering(false);
        }
        self.setRainLevel(0.0F);
        self.setThunderLevel(0.0F);
        ci.cancel();
    }
}
