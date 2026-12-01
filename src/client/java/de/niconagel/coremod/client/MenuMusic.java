package de.niconagel.coremod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.OptionsList;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.options.SoundOptionsScreen;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.event.SelectMusicEvent;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Menümusik mit eigenem Regler ("Menümusik" unter Musik & Geräusche), unabhängig von Minecrafts Musik-Regler:
 * läuft auf "Master", nur die Gesamtlautstärke und der eigene Regler zählen.
 * <p>
 * Läuft ohne Welt und im Hauptmenü auf dem Server, auch durch das Verbinden hindurch (statischer Puffer + SoundEngineMixin),
 * und blendet beim Spawnen in die Welt sanft aus. Solange sie läuft, schweigt Minecrafts eigene Musik.
 */
@EventBusSubscriber(modid = CoremodClient.MOD_ID, value = Dist.CLIENT)
public final class MenuMusic extends AbstractTickableSoundInstance {

    private static final SoundEvent SOUND = SoundEvent.createVariableRangeEvent(
            ResourceLocation.fromNamespaceAndPath(CoremodClient.MOD_ID, "menu_music"));
    private static final Path FILE = FMLPaths.CONFIGDIR.get().resolve("coremod_client-menumusik.txt");
    private static final int FADE_OUT_TICKS = 50;
    private static final int FADE_IN_TICKS = 20;

    static final OptionInstance<Double> VOLUME = new OptionInstance<>("Menümusik", OptionInstance.noTooltip(),
            (caption, value) -> Options.genericValueOrOffLabel(caption, (int) Math.round(value * 100)),
            OptionInstance.UnitDouble.INSTANCE, load(), MenuMusic::save);

    private static MenuMusic current;
    private static boolean wanted;
    private static boolean allowStop;
    private static float fade = 1f;

    private MenuMusic() {
        super(SOUND, SoundSource.MASTER, RandomSource.create());
        looping = true;
        delay = 0;
        relative = true;
        attenuation = Attenuation.NONE;
        volume = VOLUME.get().floatValue();
    }

    /** Für SoundEngineMixin: diese Instanz überlebt Minecrafts "alle Geräusche stoppen" beim Weltwechsel. */
    public static SoundInstance playing() {
        return current;
    }

    /** Für SoundEngineMixin: nur wir selbst dürfen die Menümusik nach dem Ausblenden stoppen. */
    public static boolean stopping() {
        return allowStop;
    }

    @Override
    public void tick() {
        volume = VOLUME.get().floatValue() * fade * fade;
    }

    @Override
    public boolean canStartSilent() {
        return true;
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || MainMenuClient.inMenu || MainMenuClient.awaitingMenu()) wanted = true;
        else if (minecraft.screen == null) wanted = false;   // im Spiel angekommen; dazwischen (Laden) bleibt es, wie es ist

        if (VOLUME.get() <= 0) {
            stopCurrent(minecraft);
            return;
        }

        if (wanted) {
            fade = Math.min(1f, fade + 1f / FADE_IN_TICKS);
            if (current == null || !minecraft.getSoundManager().isActive(current)) {
                fade = 1f;
                current = new MenuMusic();
                minecraft.getSoundManager().play(current);
            }
        } else if (current != null) {
            fade = Math.max(0f, fade - 1f / FADE_OUT_TICKS);
            if (fade <= 0f || !minecraft.getSoundManager().isActive(current)) {
                stopCurrent(minecraft);
            }
        }
    }

    private static void stopCurrent(Minecraft minecraft) {
        if (current == null) return;
        allowStop = true;
        try {
            minecraft.getSoundManager().stop(current);
            current.stop();
        } finally {
            allowStop = false;
            current = null;
        }
    }

    @SubscribeEvent
    public static void onMusic(SelectMusicEvent event) {
        if (current != null) event.setMusic(null);
    }

    /** Regler in Musik & Geräusche, unter den Minecraft-Reglern. */
    @SubscribeEvent
    public static void onSoundOptions(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof SoundOptionsScreen)) return;
        for (GuiEventListener listener : event.getListenersList()) {
            if (listener instanceof OptionsList list) list.addBig(VOLUME);
        }
    }

    private static double load() {
        try {
            return Files.exists(FILE) ? Mth.clamp(Double.parseDouble(Files.readString(FILE).trim()), 0, 1) : 0.5;
        } catch (IOException | NumberFormatException e) {
            return 0.5;
        }
    }

    private static void save(double value) {
        try {
            Files.writeString(FILE, Double.toString(value));
        } catch (IOException e) {
            LoggerFactory.getLogger(MenuMusic.class).warn("[CoreMod] Menümusik-Lautstärke nicht gespeichert", e);
        }
    }
}
