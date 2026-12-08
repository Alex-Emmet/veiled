package net.methanium.veiled.client.atmosphere.temporal;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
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
    private static final Frame INACTIVE = new Frame(false, false, false, false, false, new Vector4f(0.0f), new Vector2f(), 0, 0, 0.0f,
        new LightingInvalidationPlan(false, List.of(), null), new Vector4f(0.0f), new Vector4f(0.0f), new Vector4f(0.0f),
        new LocalHistoryView(0, 0, new Vector2f(), new Vector4f()));
    private static final ClientLightingChanges LIGHTING_CHANGES = new ClientLightingChanges(256);
    private static final ArrayDeque<View> VIEWS = new ArrayDeque<>();
    private static Frame primaryFrame = INACTIVE;
    private static WeakReference<Object> pipeline = new WeakReference<>(null);
    private static Matrix4f previousProjection = new Matrix4f();
    private static Vec3 previousCamera = Vec3.ZERO;
    private static float previousPitch;
    private static float previousYaw;
    private static Vector2f previousRenderEpoch = new Vector2f();
    private static int previousFrame = -1;
    private static int epoch = 1;
    private static int localHistoryEpoch = 1;
    private static long previousLightingRevision;
    private static final AtomicLong LIGHTING_REVISION = new AtomicLong();

    private ClientTemporalFrame() {}

    public enum TransparencyMode { CLASSIC, IMPROVED, WIREFRAME }

    public static void enter(CameraRenderState state, boolean alternate, TransparencyMode transparency) {
        if (alternate && ++localHistoryEpoch == 0) localHistoryEpoch = 1;
        VIEWS.push(new View(state, alternate, transparency));
    }

    public static void leave() {
        VIEWS.pop();
    }

    public static void freeze(Object currentPipeline, boolean compatible, boolean localEmissionSupported,
            boolean opticalHistoryTargetsReady, boolean fogVolumeTargetsReady, int frameIndex,
            int width, int height, float shadowCoverage) {
        var view = VIEWS.peek();
        if (view == null || view.alternate()) return;

        var camera = view.camera();
        Vector2f renderEpoch = ClientShaderHistory.uniform();
        int opticalEpoch = ClientShaderHistory.opticalEpoch();
        var client = Minecraft.getInstance();
        var lightingWork = client.level instanceof ClientLightingWork work
            ? work.veiled$snapshotLightWork() : ClientLightingWork.Snapshot.EMPTY;
        var lighting = LIGHTING_CHANGES.freeze(client.level, client.getConnection(), lightingWork, localEmissionSupported);
        long lightingRevision = LIGHTING_REVISION.get();
        boolean interactive = camera.initialized;
        boolean active = compatible && interactive && view.transparency() == TransparencyMode.CLASSIC
            && width > 0 && height > 0 && camera.projectionMatrix.isFinite()
            && Math.abs(camera.projectionMatrix.determinant()) > 1e-8f;
        Vec3 displacement = camera.pos.subtract(previousCamera);
        boolean viewContinuous = interactive && primaryFrame.interactive() && currentPipeline == pipeline.get()
            && frameIndex == previousFrame + 1
            && displacement.lengthSqr() <= 64.0;
        boolean sameProjection = active && primaryFrame.active() && viewContinuous
            && width == primaryFrame.width() && height == primaryFrame.height()
            && shadowCoverage == primaryFrame.shadowCoverage()
            && previousProjection.equals(camera.projectionMatrix, 1e-5f)
            && Math.abs(camera.xRot - previousPitch) < 65.0f
            && Math.abs(Mth.wrapDegrees(camera.yRot - previousYaw)) < 65.0f;
        boolean cameraContinuous = viewContinuous && renderEpoch.equals(previousRenderEpoch);
        boolean consecutive = sameProjection && cameraContinuous && !lighting.globalReset()
            && previousLightingRevision == lightingRevision;
        boolean localConsecutive = sameProjection && opticalHistoryTargetsReady && primaryFrame.opticalHistoryTargetsReady()
            && primaryFrame.localHistory().opticalEpoch() == opticalEpoch
            && primaryFrame.localHistory().viewEpoch() == localHistoryEpoch;
        if (!localConsecutive && ++localHistoryEpoch == 0) localHistoryEpoch = 1;
        var localJitter = localConsecutive ? new Vector2f(primaryFrame.jitter().x, primaryFrame.jitter().y) : new Vector2f();
        var localCameraDelta = localConsecutive
            ? new Vector4f((float) displacement.x, (float) displacement.y, (float) displacement.z, 1.0f) : new Vector4f();
        var localHistory = new LocalHistoryView(opticalEpoch, localHistoryEpoch, localJitter, localCameraDelta);

        if (!consecutive) {
            if (++epoch == 0) epoch = 1;
            HandTemporalFrame.reset();
        }

        Vector4f jitter = new Vector4f(0.0f);
        if (active) {
            int sample = (frameIndex & 7) + 1;
            jitter.set((halton(sample, 2) - 0.5f) / width, (halton(sample, 3) - 0.5f) / height,
                consecutive ? primaryFrame.jitter().x : 0.0f, consecutive ? primaryFrame.jitter().y : 0.0f);
            previousProjection.set(camera.projectionMatrix);
            previousPitch = camera.xRot;
            previousYaw = camera.yRot;
        }

        var cameraDelta = new Vector4f(0.0f);
        if (cameraContinuous) {
            cameraDelta.set((float) displacement.x, (float) displacement.y, (float) displacement.z, 1.0f);
        }
        if (interactive) previousCamera = camera.pos;

        pipeline = new WeakReference<>(currentPipeline);
        previousFrame = frameIndex;
        previousRenderEpoch = renderEpoch;
        previousLightingRevision = lightingRevision;
        var min = new Vector4f(0.0f);
        var max = new Vector4f(0.0f);
        var region = lighting.region();
        if (consecutive && region != null) {
            min.set((float) (region.minX() - camera.pos.x), (float) (region.minY() - camera.pos.y),
                (float) (region.minZ() - camera.pos.z), 1.0f);
            max.set((float) (region.maxX() - camera.pos.x), (float) (region.maxY() - camera.pos.y),
                (float) (region.maxZ() - camera.pos.z), 1.0f);
        }
        primaryFrame = new Frame(active, consecutive, interactive, active && opticalHistoryTargetsReady, interactive && fogVolumeTargetsReady, jitter, new Vector2f(epoch & 0xffff, epoch >>> 16),
            width, height, shadowCoverage, lighting, min, max, cameraDelta, localHistory);
    }

    public static Frame current() {
        var view = VIEWS.peek();
        return view != null && !view.alternate() ? primaryFrame : INACTIVE;
    }

    public static CameraRenderState currentCamera() {
        var view = VIEWS.peek();
        return view != null && !view.alternate() ? view.camera() : null;
    }

    public static TransparencyMode transparencyMode() {
        var view = VIEWS.peek();
        return view != null && !view.alternate() ? view.transparency() : null;
    }

    public static void trackLightingChange(ClientLevel level, long position, int previousEmission, int nextEmission,
            ChangeKind kind) {
        if (level != Minecraft.getInstance().level) return;
        LIGHTING_CHANGES.record(level, position, previousEmission, nextEmission, kind);
    }

    public static void includeLightingInfluence(ClientLightingChanges.ReactiveRegion region) {
        var camera = currentCamera();
        var frame = current();
        if (camera == null || !frame.consecutive()) return;

        var min = new Vector4f((float) (region.minX() - camera.pos.x), (float) (region.minY() - camera.pos.y),
            (float) (region.minZ() - camera.pos.z), 1.0f);
        var max = new Vector4f((float) (region.maxX() - camera.pos.x), (float) (region.maxY() - camera.pos.y),
            (float) (region.maxZ() - camera.pos.z), 1.0f);
        if (frame.localLightMin().w > 0.0f) {
            min.min(frame.localLightMin());
            max.max(frame.localLightMax());
        }
        primaryFrame = new Frame(frame.active(), frame.consecutive(), frame.interactive(), frame.opticalHistoryTargetsReady(),
            frame.fogVolumeTargetsReady(), frame.jitter(), frame.epoch(), frame.width(), frame.height(), frame.shadowCoverage(),
            frame.lighting(), min, max, frame.cameraDelta(), frame.localHistory());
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

    public record Frame(boolean active, boolean consecutive, boolean interactive, boolean opticalHistoryTargetsReady,
                        boolean fogVolumeTargetsReady,
                        Vector4f jitter, Vector2f epoch,
                        int width, int height, float shadowCoverage, LightingInvalidationPlan lighting,
                        Vector4f localLightMin, Vector4f localLightMax, Vector4f cameraDelta, LocalHistoryView localHistory) {}

    public record LocalHistoryView(int opticalEpoch, int viewEpoch, Vector2f previousJitter, Vector4f cameraDelta) {}

    private record View(CameraRenderState camera, boolean alternate, TransparencyMode transparency) {}
}
