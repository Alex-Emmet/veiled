package net.methanium.veiled.client.atmosphere.scene;

import java.util.ArrayDeque;
import net.methanium.veiled.client.atmosphere.ClientShaderHistory;
import net.methanium.veiled.client.photography.CapturePurpose;
import net.minecraft.client.renderer.state.level.CameraRenderState;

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
