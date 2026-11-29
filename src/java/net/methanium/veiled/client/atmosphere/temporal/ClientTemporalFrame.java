package net.methanium.veiled.client.atmosphere.temporal;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.client.atmosphere.temporal.ClientLightingChanges.ChangeKind;
import net.methanium.veiled.client.atmosphere.temporal.ClientLightingChanges.LightingInvalidationPlan;
import net.methanium.veiled.client.atmosphere.ClientShaderHistory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector4f;

public final class ClientTemporalFrame {
    private static final Frame INACTIVE = new Frame(false, false, false, new Vector4f(), new Vector2f(), 0, 0, 0.0f,
        new LightingInvalidationPlan(false, List.of(), List.of()));
    private static final ClientLightingChanges LIGHTING_CHANGES = new ClientLightingChanges(256);
    private static Frame frame = INACTIVE;
    private static CameraRenderState camera;
    private static boolean alternateView;
    private static boolean classic;
    private static WeakReference<Object> pipeline = new WeakReference<>(null);
    private static Matrix4f previousProjection = new Matrix4f();
    private static Vec3 previousCamera = Vec3.ZERO;
    private static float previousPitch;
    private static float previousYaw;
    private static Vector2f previousRenderEpoch = new Vector2f();
    private static int previousFrame = -1;
    private static int epoch = 1;
    private static long previousLightingRevision;
    private static final AtomicLong LIGHTING_REVISION = new AtomicLong();

    private ClientTemporalFrame() {}

    public static void enter(CameraRenderState state, boolean alternate, boolean classicTransparency) {
        camera = state;
        alternateView = alternate;
        classic = classicTransparency;
    }

    public static void leave() {
        camera = null;
    }

    public static void freeze(Object currentPipeline, boolean compatible, int frameIndex, int width, int height, float shadowCoverage) {
        Vector2f renderEpoch = ClientShaderHistory.uniform();
        var client = Minecraft.getInstance();
        boolean transportPending = client.level instanceof ClientLightingWork work && work.veiled$hasPendingLightWork();
        var lighting = LIGHTING_CHANGES.freeze(client.level, client.getConnection(), transportPending);
        long lightingRevision = LIGHTING_REVISION.get();
        boolean interactive = camera != null && camera.initialized && !alternateView;
        boolean active = compatible && interactive && classic
            && width > 0 && height > 0 && camera.projectionMatrix.isFinite()
            && Math.abs(camera.projectionMatrix.determinant()) > 1e-8f;
        boolean consecutive = active && frame.active() && currentPipeline == pipeline.get()
            && width == frame.width() && height == frame.height()
            && frameIndex == previousFrame + 1 && renderEpoch.equals(previousRenderEpoch)
            && !lighting.globalReset() && previousLightingRevision == lightingRevision
            && shadowCoverage == frame.shadowCoverage()
            && previousProjection.equals(camera.projectionMatrix, 1e-5f)
            && camera.pos.distanceToSqr(previousCamera) <= 64.0
            && Math.abs(camera.xRot - previousPitch) < 65.0f
            && Math.abs(Mth.wrapDegrees(camera.yRot - previousYaw)) < 65.0f;

        if (!consecutive && ++epoch == 0) epoch = 1;

        Vector4f jitter = new Vector4f();
        if (active) {
            int sample = (frameIndex & 7) + 1;
            jitter.set((halton(sample, 2) - 0.5f) / width, (halton(sample, 3) - 0.5f) / height,
                consecutive ? frame.jitter().x : 0.0f, consecutive ? frame.jitter().y : 0.0f);
            previousProjection.set(camera.projectionMatrix);
            previousCamera = camera.pos;
            previousPitch = camera.xRot;
            previousYaw = camera.yRot;
        }

        pipeline = new WeakReference<>(currentPipeline);
        previousFrame = frameIndex;
        previousRenderEpoch = renderEpoch;
        previousLightingRevision = lightingRevision;
        frame = new Frame(active, consecutive, interactive, jitter, new Vector2f(epoch & 0xffff, epoch >>> 16),
            width, height, shadowCoverage, lighting);
    }

    public static Frame current() { return frame; }

    public static void trackLightingChange(ClientLevel level, long position, int previousEmission, int nextEmission,
            ChangeKind kind) {
        if (level != Minecraft.getInstance().level) return;
        LIGHTING_CHANGES.record(level, position, previousEmission, nextEmission, kind);
        invalidateLighting();
    }

    public static void invalidateLighting() { LIGHTING_REVISION.incrementAndGet(); }

    private static float halton(int sample, int base) {
        float value = 0.0f;
        float place = 1.0f;
        while (sample > 0) {
            place /= base;
            value += place * (sample % base);
            sample /= base;
        }
        return value;
    }

    public record Frame(boolean active, boolean consecutive, boolean interactive, Vector4f jitter, Vector2f epoch,
                        int width, int height, float shadowCoverage, LightingInvalidationPlan lighting) {}
}
