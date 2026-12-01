package de.niconagel.coremod.client.mixin;

import de.niconagel.coremod.client.MenuMusic;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Map;

/**
 * Hält die Menümusik in der Sound-Engine am Leben, außer wenn die Sound-Engine selbst heruntergefahren wird
 * ({@code destroy()}, z.B. beim Resourcepack-Reload) oder {@link MenuMusic} sie nach dem Ausblenden selbst stoppt.
 */
@Mixin(SoundEngine.class)
public abstract class SoundEngineMixin {

    @Shadow
    private boolean loaded;

    @Shadow
    @Final
    private Map<SoundInstance, ChannelAccess.ChannelHandle> instanceToChannel;

    @Shadow
    @Final
    private Map<SoundInstance, Integer> queuedSounds;

    @Shadow
    @Final
    private List<TickableSoundInstance> queuedTickableSounds;

    @Shadow
    public abstract void stop(SoundInstance sound);

    @Unique
    private boolean coremod$destroying;

    @Inject(method = "destroy()V", at = @At("HEAD"))
    private void coremod$beforeDestroy(CallbackInfo ci) {
        coremod$destroying = true;
    }

    @Inject(method = "destroy()V", at = @At("RETURN"))
    private void coremod$afterDestroy(CallbackInfo ci) {
        coremod$destroying = false;
    }

    @Inject(method = "stopAll()V", at = @At("HEAD"), cancellable = true)
    private void coremod$keepMenuMusic(CallbackInfo ci) {
        SoundInstance music = MenuMusic.playing();
        if (coremod$destroying || !loaded || music == null) return;
        if (!instanceToChannel.containsKey(music) && !queuedSounds.containsKey(music)) return;
        // stop() räumt die Einträge im nächsten Tick selbst auf
        for (SoundInstance sound : List.copyOf(instanceToChannel.keySet())) {
            if (sound != music) stop(sound);
        }
        queuedSounds.keySet().removeIf(sound -> sound != music);
        queuedTickableSounds.removeIf(sound -> sound != music);
        ci.cancel();
    }

    @Inject(method = "stop(Lnet/minecraft/client/resources/sounds/SoundInstance;)V", at = @At("HEAD"), cancellable = true)
    private void coremod$protectMenuMusic(SoundInstance sound, CallbackInfo ci) {
        if (!coremod$destroying && sound != null && sound == MenuMusic.playing() && !MenuMusic.stopping()) {
            ci.cancel();
        }
    }
}
