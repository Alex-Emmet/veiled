package net.methanium.veiled.client.navigation;

import java.util.List;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.photography.CapturePurpose;
import net.methanium.veiled.client.presentation.GuidanceAppearance;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Points from the screen edge to the next corner once the player has looked away from the guidance for a while. */
final class GuidanceArrow {
    private static final Identifier SPRITE = Veiled.id("hud/guidance_arrow");
    private static final double DELAY = 3;
    // The arrow leaves only once guidance is clearly inside the view, not as soon as it touches the edge.
    private static final double EDGE = 1, INSIDE = .85;
    private static final double FADE_RATE = 10, TURN_RATE = 12;
    // Something straight behind has no side, so the arrow keeps the one it is on.
    private static final double BEHIND = .12;
    private static final int SIZE = 16, SIDE_MARGIN = 22, TOP_MARGIN = 44, BOTTOM_MARGIN = 72;
    private static final double PULSE_SECONDS = 1.6;

    private double away, opacity, angle;
    private boolean shown;

    void register() {
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, Veiled.id("guidance_arrow"), (graphics, delta) -> extract(graphics));
    }

    boolean shown() { return shown; }

    void clear() {
        away = opacity = angle = 0;
        shown = false;
    }

    /** {@code guidance} holds points on everything that currently guides the player. */
    void update(double seconds, List<Vec3> guidance, Vec3 corner, CameraRenderState camera, Predicate<Vec3> unobstructed) {
        if (guidance.isEmpty() || corner == null) {
            clear();
            return;
        }
        double edge = shown ? INSIDE : EDGE;
        if (guidance.stream().anyMatch(point -> inView(point, camera, edge) && unobstructed.test(point))) {
            away = 0;
            shown = false;
        } else {
            away += seconds;
            shown = away >= DELAY;
        }

        double wanted = shown ? 1 : 0;
        if (shown) {
            double turn = Mth.wrapDegrees(Math.toDegrees(direction(corner, camera) - angle));
            angle += Math.toRadians(turn) * (opacity < .01 ? 1 : 1 - Math.exp(-TURN_RATE * seconds));
        }
        opacity = Math.abs(wanted - opacity) < .01 ? wanted : Mth.lerp(1 - Math.exp(-FADE_RATE * seconds), opacity, wanted);
    }

    private static Vector3f toView(Vec3 point, CameraRenderState camera) {
        return camera.viewRotationMatrix.transformPosition(point.subtract(camera.pos).toVector3f());
    }

    private static boolean inView(Vec3 point, CameraRenderState camera, double edge) {
        var clip = camera.projectionMatrix.transform(new Vector4f(toView(point, camera), 1));
        return clip.w > 0 && Math.abs(clip.x) < edge * clip.w && Math.abs(clip.y) < edge * clip.w;
    }

    /** The screen angle to a point, clockwise from the right. */
    private double direction(Vec3 point, CameraRenderState camera) {
        var view = toView(point, camera).normalize();
        double x = view.x, y = view.y;
        if (view.z > 0) {
            // Turning is the way to see something behind, so height hardly counts.
            y *= .25;
            if (Math.abs(x) < BEHIND) x = Math.copySign(BEHIND, Math.cos(angle));
        }
        return Math.atan2(-y, x);
    }

    private void extract(GuiGraphicsExtractor graphics) {
        var client = Minecraft.getInstance();
        if (opacity <= 0 || client.gui.screen() != null) return;
        var purpose = CapturePurpose.of(client.gameRenderer.gameRenderState().levelRenderState);
        if (purpose != null && purpose.omitsGuidance()) return;
        var settings = GuidanceAppearance.SETTINGS;
        double x = Math.cos(angle), y = Math.sin(angle);
        double middle = graphics.guiHeight() / 2.;
        double reach = Math.min(Math.max(0, graphics.guiWidth() / 2. - SIDE_MARGIN) / Math.max(1e-6, Math.abs(x)),
            Math.max(0, middle - (y < 0 ? TOP_MARGIN : BOTTOM_MARGIN)) / Math.max(1e-6, Math.abs(y)));
        double pulse = settings.reducedMotion() ? 1
            : .85 + .15 * Math.cos(Util.getMillis() / 1000. * 2 * Math.PI / PULSE_SECONDS);

        var pose = graphics.pose();
        pose.pushMatrix();
        pose.translate((float) (graphics.guiWidth() / 2. + x * reach), (float) (middle + y * reach));
        pose.rotate((float) angle);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, SPRITE, -SIZE / 2, -SIZE / 2, SIZE, SIZE,
            ARGB.color((int) (255 * opacity * pulse), settings.tintRgb()));
        pose.popMatrix();
    }
}
