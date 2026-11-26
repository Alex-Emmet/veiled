package net.methanium.veiled.client.photography;

import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.methanium.veiled.client.panorama.minecraft.MinecraftPanoramaCapture;
import net.methanium.veiled.network.payload.photography.CameraCapturePayload;
import net.minecraft.client.renderer.state.level.LevelRenderState;

// Why one extracted level view is drawn. Drawing and readback read this snapshot, never the live request queue.
public record CapturePurpose(ClientPhotographCapture.Shutter shutter, boolean panorama) {
    public static final RenderStateDataKey<CapturePurpose> KEY = RenderStateDataKey.create(() -> "veiled capture purpose");

    public static void register() {
        LevelExtractionEvents.END_EXTRACTION.register(context ->
            ((FabricRenderState) context.levelState()).setData(KEY, extract()));
    }

    public CameraCapturePayload photograph() { return shutter == null ? null : shutter.request(); }

    public boolean omitsGuidance() { return panorama || shutter != null; }

    // A request arriving after this extraction waits for the next classified view.
    private static CapturePurpose extract() {
        if (MinecraftPanoramaCapture.view() != null) return new CapturePurpose(null, true);
        return new CapturePurpose(ClientPhotographCapture.claimForExtraction(), false);
    }

    public static CapturePurpose of(LevelRenderState state) {
        return ((FabricRenderState) state).getData(KEY);
    }
}
