package de.niconagel.coremod.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector3f;

/**
 * Nächster Halt der laufenden Fahrt beim Fahrer: Darstellungsart, Farbe, Textgröße und optionales HUD
 * richten sich nach {@link GameplaySettings}. Ferne Halte werden vor die Far-Clip-Plane projiziert und ohne Nebel
 * gezeichnet, damit sie auch bei großer Entfernung (z.B. mit Distant Horizons) sichtbar bleiben.
 */
@EventBusSubscriber(modid = CoremodClient.MOD_ID, value = Dist.CLIENT)
public final class Haltanzeige {

    private static CoremodClient.FahrtState state = CoremodClient.FahrtState.NONE;

    private Haltanzeige() {
    }

    static void update(CoremodClient.FahrtState newState) {
        state = newState;
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        state = CoremodClient.FahrtState.NONE;
    }

    /** Der nächste Halt, oder null: keine Fahrt oder alle Halte erledigt. */
    private static CoremodClient.Marker next() {
        int next = state.done().indexOf(false);
        return next < 0 ? null : state.stops().get(next);
    }

    private static CoremodClient.Marker activeWorldGoal(GameplaySettings.Data settings) {
        int nextIndex = state.done().indexOf(false);
        if (nextIndex < 0) return null;
        if (GameplaySettings.GoalStops.byId(settings.stopGuides()) == GameplaySettings.GoalStops.FIRST_ONLY && nextIndex > 0) {
            return null;
        }
        return state.stops().get(nextIndex);
    }

    /** Hält Marker innerhalb der OpenGL-Far-Plane ({@code maxDistance}), behält aber Blickrichtung und reale Entfernung. */
    static double clampScale(double distance, double maxDistance) {
        return distance > maxDistance && distance > 1e-6 ? maxDistance / distance : 1.0;
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        GameplaySettings.Data settings = GameplaySettings.get();
        CoremodClient.Marker next = activeWorldGoal(settings);
        Minecraft minecraft = Minecraft.getInstance();
        if (next == null || minecraft.level == null || event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;

        GameplaySettings.GoalStyle style = GameplaySettings.GoalStyle.byId(settings.goalStyle());
        if (!style.showsBeam() && !style.showsPoint()) return;

        GameplaySettings.GoalColor color = GameplaySettings.GoalColor.byId(settings.goalColor());
        Vec3 eye = event.getCamera().getPosition();
        Vector3f p = next.position();
        double dx = p.x() - eye.x;
        double dy = p.y() - eye.y;
        double dz = p.z() - eye.z;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double maxDist = Math.max(48.0, minecraft.gameRenderer.getDepthFar() * 0.65);
        double posScale = clampScale(distance, maxDist);

        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();

        float prevFogStart = RenderSystem.getShaderFogStart();
        float prevFogEnd = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(Float.MAX_VALUE);
        RenderSystem.setShaderFogEnd(Float.MAX_VALUE);
        try {
            if (style.showsBeam()) {
                poseStack.pushPose();
                poseStack.translate(dx * posScale, dy * posScale, dz * posScale);
                float widthScale = posScale < 1.0 ? (float) Math.max(1.25, maxDist / 160.0) : 1.0f;
                float heightScale = posScale < 1.0 ? (float) Math.max(posScale, 0.5) : 1.0f;
                poseStack.scale(widthScale, heightScale, widthScale);
                // Der Strahl steht mittig im Block, deshalb um einen halben Block zurück
                poseStack.translate(-0.5, 0, -0.5);
                BeaconRenderer.renderBeaconBeam(poseStack, buffers, BeaconRenderer.BEAM_LOCATION,
                        event.getPartialTick().getGameTimeDeltaPartialTick(false), 1.0f, minecraft.level.getGameTime(),
                        0, settings.beaconBeamHeight(), color.argb(), 0.2f, 0.25f);
                poseStack.popPose();
                buffers.endBatch();
            } else if (style.showsPoint()) {
                poseStack.pushPose();
                poseStack.translate(dx * posScale, dy * posScale, dz * posScale);
                float pointScale = posScale < 1.0 ? (float) Math.max(1.0, maxDist / 160.0) : 1.0f;
                poseStack.scale(pointScale, pointScale, pointScale);
                VertexConsumer lines = buffers.getBuffer(RenderType.lines());
                drawSmallPoint(lines, poseStack.last(), new Vector3f(0, 0, 0), color.rgb());
                buffers.endBatch(RenderType.lines());
                poseStack.popPose();
            }
        } finally {
            RenderSystem.setShaderFogStart(prevFogStart);
            RenderSystem.setShaderFogEnd(prevFogEnd);
        }
    }

    private static void drawSmallPoint(VertexConsumer lines, PoseStack.Pose pose, Vector3f p, int rgb) {
        Vector3f base = new Vector3f(p);
        Vector3f top = new Vector3f(p).add(0, 1.4f, 0);
        Weltauswahl.segment(lines, pose, base, top, rgb, 255);
        Weltauswahl.segment(lines, pose, new Vector3f(p).add(-0.45f, 0, 0), new Vector3f(p).add(0.45f, 0, 0), rgb, 255);
        Weltauswahl.segment(lines, pose, new Vector3f(p).add(0, 0, -0.45f), new Vector3f(p).add(0, 0, 0.45f), rgb, 255);
        // Kleiner Diamant über dem Fußpunkt, damit der Punkt auch schräg von oben klar erkennbar bleibt
        Vector3f c = new Vector3f(p).add(0, 0.9f, 0);
        Vector3f[] ring = {
                new Vector3f(c).add(0.3f, 0, 0),
                new Vector3f(c).add(0, 0, 0.3f),
                new Vector3f(c).add(-0.3f, 0, 0),
                new Vector3f(c).add(0, 0, -0.3f)
        };
        for (int i = 0; i < 4; i++) {
            Weltauswahl.segment(lines, pose, ring[i], ring[(i + 1) % 4], rgb, 255);
        }
    }

    /** Name und Entfernung erst ganz am Ende, siehe {@link Weltauswahl#labelPose}. */
    @SubscribeEvent
    public static void onRenderLabels(RenderLevelStageEvent event) {
        GameplaySettings.Data settings = GameplaySettings.get();
        CoremodClient.Marker next = activeWorldGoal(settings);
        if (next == null || event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;

        GameplaySettings.GoalStyle style = GameplaySettings.GoalStyle.byId(settings.goalStyle());
        if (!style.showsText(settings.showGoalText())) return;

        Minecraft minecraft = Minecraft.getInstance();
        Camera camera = event.getCamera();
        Vec3 eye = camera.getPosition();
        Vector3f p = next.position();
        double dx = p.x() - eye.x;
        double dy = p.y() - eye.y;
        double dz = p.z() - eye.z;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double maxDist = Math.max(48.0, minecraft.gameRenderer.getDepthFar() * 0.5);
        double posScale = clampScale(distance, maxDist);

        Vector3f projected = new Vector3f(
                (float) (eye.x + dx * posScale),
                (float) (eye.y + dy * posScale),
                (float) (eye.z + dz * posScale)
        );
        float heightScale = posScale < 1.0 ? (float) Math.max(posScale, 0.5) : 1.0f;

        GameplaySettings.GoalColor color = GameplaySettings.GoalColor.byId(settings.goalColor());
        MutableComponent text = Component.literal(next.label()).withStyle(color.formatting());
        if (settings.showGoalDistance()) {
            text.append(Component.literal(" · " + Zugdaten.number(distance) + " m").withStyle(ChatFormatting.GRAY));
        }

        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        float labelScale = GameplaySettings.computeLabelScale(settings, distance) * (float) posScale;
        float prevFogStart = RenderSystem.getShaderFogStart();
        float prevFogEnd = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(Float.MAX_VALUE);
        RenderSystem.setShaderFogEnd(Float.MAX_VALUE);
        try {
            Weltauswahl.label(Weltauswahl.labelPose(event), buffers, camera, projected, text,
                    settings.goalLabelHeight() * heightScale, labelScale);
            buffers.endBatch();
        } finally {
            RenderSystem.setShaderFogStart(prevFogStart);
            RenderSystem.setShaderFogEnd(prevFogEnd);
        }
    }

    /** Optionales Next-Stop-HUD oben mittig während der Fahrt. */
    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        if (!GameplaySettings.nextStopHud()) return;
        CoremodClient.Marker next = next();
        Minecraft minecraft = Minecraft.getInstance();
        if (next == null || minecraft.screen != null || minecraft.options.hideGui || minecraft.player == null) return;

        double distance = minecraft.player.position().distanceTo(new Vec3(next.position()));
        int index = state.done().indexOf(false) + 1;
        int total = state.stops().size();
        GameplaySettings.GoalColor color = GameplaySettings.goalColor();

        MutableComponent line = Component.literal("Next Stop: ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal(next.label()).withStyle(color.formatting()))
                .append(Component.literal(" · " + Zugdaten.number(distance) + " m (" + index + "/" + total + ")").withStyle(ChatFormatting.WHITE));

        GuiGraphics graphics = event.getGuiGraphics();
        int textWidth = minecraft.font.width(line);
        int centerX = graphics.guiWidth() / 2;
        int x = centerX - textWidth / 2 - 8;
        int y = 8;
        graphics.fill(x, y, x + textWidth + 16, y + 16, 0x90000000);
        graphics.drawString(minecraft.font, line, centerX - textWidth / 2, y + 4, 0xFFFFFF);
    }
}
