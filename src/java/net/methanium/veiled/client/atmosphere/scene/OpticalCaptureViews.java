package net.methanium.veiled.client.atmosphere.scene;

import net.irisshaders.iris.uniforms.CameraUniforms;
import net.methanium.veiled.client.atmosphere.ClientLanternFrame;
import net.methanium.veiled.client.atmosphere.LanternSourceTexture;
import net.methanium.veiled.client.atmosphere.ShaderGpuTimings;
import net.methanium.veiled.client.panorama.minecraft.MinecraftPanoramaCapture;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

final class OpticalCaptureViews implements AutoCloseable {
    record Binding(IrisOpticalScene.TerrainSnapshot terrain, SceneActorMeshes actors, LanternSourceTexture lanterns) {}

    private final int extent;
    private final boolean actorSupport, lanternSupport;
    private SceneActorMeshes actors;
    private LanternSourceTexture lanterns;
    private boolean attempted;
    private int epoch;

    OpticalCaptureViews(int extent, boolean actorSupport, boolean lanternSupport) {
        this.extent = extent;
        this.actorSupport = actorSupport;
        this.lanternSupport = lanternSupport;
    }

    void bind(IrisOpticalScene scene, ClientRenderView view, ShaderGpuTimings.Capture capture) {
        var client = Minecraft.getInstance();
        if (!view.camera.initialized || client.level == null) return;

        var center = CameraUniforms.getCameraPositionInt(CameraUniforms.getUnshiftedCameraPosition());
        var anchor = new BlockPos(center.x, center.y, center.z);
        var snapshot = scene.captureSnapshot(client.level, anchor);
        if (view.kind == ClientRenderView.Kind.PANORAMA) {
            if (!MinecraftPanoramaCapture.wantsOpticalScene() || !scene.expectsTerrainAt(client.level, anchor)) {
                view.opticalStatus = "baseline lighting for this panorama";
            } else if (snapshot == null || !snapshot.covered()) {
                view.opticalStatus = "waiting for terrain coverage";
                MinecraftPanoramaCapture.observeOpticalScene(null, true);
            } else if (snapshot.animatedAtlas()) {
                view.opticalStatus = "animated terrain requires baseline lighting";
            } else {
                view.optical = new Binding(snapshot, null, null);
                view.opticalStatus = "terrain ready, indirect history disabled";
                MinecraftPanoramaCapture.observeOpticalScene(snapshot, false);
            }
            return;
        }
        if (snapshot == null) {
            view.opticalStatus = "shutter has no matching terrain publication";
            return;
        }

        if (!attempted) {
            attempted = true;
            actors = actorSupport ? SceneActorMeshes.allocate() : null;
            lanterns = lanternSupport ? LanternSourceTexture.allocate() : null;
        }
        if (epoch != snapshot.epoch()) {
            epoch = snapshot.epoch();
            if (actors != null) actors.reset();
        }
        SceneCaptureBudget.publish(capture, budget -> {
            SceneActorMeshes captured = null;
            if (actors != null) {
                long start = budget.startPhase();
                boolean ready = actors.capture(client, view.camera, extent, epoch, budget);
                budget.endPhase(SceneCaptureBudget.Phase.ACTOR_CAPTURE, start);
                if (ready) {
                    start = budget.startPhase();
                    try (var unpack = new OpticalPixelUnpack()) {
                        if (IrisOpticalScene.uploadActors(actors, budget)) captured = actors;
                    }
                    budget.endPhase(SceneCaptureBudget.Phase.UPLOAD, start);
                }
            }
            long start = budget.startPhase();
            if (budget.hasCpuTime() && budget.reserveTransfer(LanternSourceTexture.MAX_UPLOAD_BYTES)) {
                ClientLanternFrame.prepare(client, view.camera, lanterns, budget.profiling() ? budget::submitted : null);
            }
            budget.endPhase(SceneCaptureBudget.Phase.LANTERN, start);
            view.optical = new Binding(snapshot, captured, lanterns);
            view.opticalStatus = captured == null ? "terrain ready, actor meshes unavailable"
                : "geometry ready, indirect history disabled";
            return snapshot.covered() && (!actorSupport || captured != null && captured.coverageComplete())
                && (!lanternSupport || ClientLanternFrame.sourceHistoryComplete());
        }, () -> scene.captureStatus() + (actors == null ? "" : actors.captureStatus()));
    }

    @Override public void close() {
        if (actors != null) actors.close();
        if (lanterns != null) lanterns.close();
    }
}
