package net.methanium.veiled.client.atmosphere.scene;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayDeque;
import java.util.Set;
import net.methanium.veiled.client.atmosphere.ClientShaderHistory;
import net.methanium.veiled.client.photography.CapturePurpose;
import net.minecraft.client.renderer.feature.phase.FeatureRenderPhase;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector2f;
import org.joml.Vector4f;
import org.joml.Vector4i;

public final class ClientRenderView implements AutoCloseable {
    private static final ArrayDeque<ClientRenderView> VIEWS = new ArrayDeque<>();
    private static long nextSerial;

    enum Kind { GAMEPLAY, PHOTOGRAPH, PANORAMA }

    final CameraRenderState camera;
    final Kind kind;
    OpticalCaptureViews.Binding optical;
    String opticalStatus = "unavailable";
    private final long serial = ++nextSerial;
    private float shadowCoverage;
    private boolean waterLayerClear;
    private WaterForwardCoverage waterCapture;
    private WaterForwardCoverage waterCoverage;

    private ClientRenderView(CameraRenderState camera, Kind kind) {
        this.camera = camera;
        this.kind = kind;
    }

    public static ClientRenderView enter(CameraRenderState camera, CapturePurpose capture) {
        var kind = camera.isPanoramicMode || capture != null && capture.panorama() ? Kind.PANORAMA
            : capture != null && capture.shutter() != null ? Kind.PHOTOGRAPH : Kind.GAMEPLAY;
        var view = new ClientRenderView(camera, kind);
        VIEWS.push(view);
        return view;
    }

    static ClientRenderView current() {
        return VIEWS.peek();
    }

    public static long serial() {
        var view = current();
        return view == null ? 0 : view.serial;
    }

    public static boolean alternate() {
        var view = current();
        return view != null && !view.primary();
    }

    public static void recordShadowCoverage(float distance) {
        var view = current();
        if (view != null) view.shadowCoverage = distance;
    }

    public static float shadowCoverage() {
        var view = current();
        return view == null ? 0.0f : view.shadowCoverage;
    }

    public static void recordWaterLayer(boolean clear) {
        var view = current();
        if (view != null) view.waterLayerClear = clear;
    }

    public static void beginWaterText(Set<FeatureRenderPhase<?>> forwardPhases, Matrix4fc projection,
            int frame, int width, int height) {
        var view = current();
        if (view == null || !view.primary() || !view.camera.initialized) return;
        view.waterCapture = new WaterForwardCoverage(projection, RenderSystem.getModelViewMatrixCopy(),
            new Vector4i(frame, width, height, 0), new Vector2f(ClientShaderHistory.uniform()), forwardPhases);
    }

    public static boolean watchesWaterPhase(FeatureRenderPhase<?> phase) {
        var view = current();
        return view != null && view.waterCapture != null && view.waterCapture.watches(phase);
    }

    public static void rejectWaterText() {
        var view = current();
        if (view != null && view.waterCapture != null) view.waterCapture.reject();
    }

    public static void expectWaterText() {
        var view = current();
        if (view != null && view.waterCapture != null) view.waterCapture.expectText();
    }

    public static VertexConsumer captureWaterText(Matrix4fc pose, VertexConsumer target) {
        var view = current();
        return view == null || view.waterCapture == null ? target : view.waterCapture.capture(pose, target);
    }

    public static void finishWaterText(boolean prepared) {
        var view = current();
        if (view == null || view.waterCapture == null) return;
        var capture = view.waterCapture;
        view.waterCapture = null;
        if (prepared) {
            if (capture.clear()) view.waterLayerClear = true;
            else if (capture.complete()) view.waterCoverage = capture;
        }
    }

    private static WaterForwardCoverage publishedWaterCoverage() {
        var view = current();
        return view == null ? null : view.waterCoverage;
    }

    public static int waterTextCount() {
        var coverage = publishedWaterCoverage();
        return coverage == null ? 0 : coverage.count();
    }

    public static Vector4f waterTextBounds(int index) {
        var coverage = publishedWaterCoverage();
        return coverage == null ? new Vector4f() : coverage.bounds(index);
    }

    public static Vector4i waterTextDescriptor() {
        var coverage = publishedWaterCoverage();
        return coverage == null ? new Vector4i() : coverage.descriptor();
    }

    public static Vector2f waterTextRevision() {
        var coverage = publishedWaterCoverage();
        return coverage == null ? new Vector2f() : coverage.revision();
    }

    public static Matrix4f waterTextProjection() {
        var coverage = publishedWaterCoverage();
        return coverage == null ? new Matrix4f() : coverage.projection();
    }

    public static Matrix4f waterTextModelView() {
        var coverage = publishedWaterCoverage();
        return coverage == null ? new Matrix4f() : coverage.modelView();
    }

    public static boolean waterLayerClear() {
        var view = current();
        return view != null && view.waterLayerClear;
    }

    public boolean primary() {
        return kind == Kind.GAMEPLAY;
    }

    public boolean includesLanterns() {
        return kind != Kind.PANORAMA;
    }

    @Override public void close() {
        if (VIEWS.peek() != this) throw new IllegalStateException("Render view closed out of order");
        VIEWS.pop();
        if (!primary()) ClientShaderHistory.invalidate();
    }
}
