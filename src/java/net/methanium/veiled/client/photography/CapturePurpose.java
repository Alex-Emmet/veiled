package net.methanium.veiled.client.photography;

import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.methanium.veiled.client.panorama.minecraft.MinecraftPanoramaCapture;
import net.methanium.veiled.network.payload.photography.CameraCapturePayload;
import net.minecraft.client.renderer.state.level.LevelRenderState;

// Why one extracted level view is drawn. Drawing and readback read this snapshot, never the live request queue.
public record CapturePurpose(CameraCapturePayload photograph, boolean panorama) {
    public static final RenderStateDataKey<CapturePurpose> KEY = RenderStateDataKey.create(() -> "veiled capture purpose");

    public boolean omitsGuidance() { return panorama || photograph != null; }

    // A request arriving after this extraction waits for the next classified view.
    public static CapturePurpose extract() {
        if (MinecraftPanoramaCapture.view() != null) return new CapturePurpose(null, true);
        return new CapturePurpose(ClientPhotographCapture.claimForExtraction(), false);
    }

    public static CapturePurpose of(LevelRenderState state) {
        return ((FabricRenderState) state).getData(KEY);
    }
}
