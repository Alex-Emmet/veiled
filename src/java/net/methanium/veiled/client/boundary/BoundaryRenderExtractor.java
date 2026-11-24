package net.methanium.veiled.client.boundary;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.methanium.veiled.client.photography.CapturePurpose;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.config.model.BoundaryPresentationSettings;
import net.methanium.veiled.config.persistence.ConfigStore;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Util;

// Snapshots the accepted boundary, player body, presentation settings, camera and capture purpose for one view.
final class BoundaryRenderExtractor {
    private static final BoundaryMeshCache meshes = new BoundaryMeshCache();
    private static final BoundaryPresentationSettings presentation = ConfigStore.loadBoundaryPresentationSettings();

    private BoundaryRenderExtractor() {}

    static double textureScale() { return presentation.textureScale(); }

    static BoundaryRenderFrame extract(LevelExtractionContext context, CapturePurpose purpose) {
        var player = Minecraft.getInstance().player;
        var installed = ClientBoundaryState.installed().orElse(null);
        // Panorama views never inherit the player's boundary state.
        if (player == null || installed == null || player.isSpectator() || purpose.panorama()) return null;
        var plan = ClientBoundaryState.collisionPlan(ClientSpatialState.context(), context.level().dimension().identifier().toString());
        if (plan == null || plan.volumes().isEmpty()) return null;
        // Proximity follows the physical body, never the camera, so a third-person camera cannot reveal a distant wall.
        var body = player.getBoundingBox();
        var mesh = meshes.mesh(plan, ClientBoundaryTransfer.renderIndex(plan), presentation.textureScale(),
            body, BoundaryMaterial.OUTER_FAR_DISTANCE);
        if (mesh == null) return null;
        var cameraState = context.levelState().cameraRenderState;
        var camera = cameraState.pos;
        var window = context.gameRenderer().gameRenderState().windowRenderState;
        return new BoundaryRenderFrame(installed.update().contextId(), ClientSpatialState.connectionEpoch(),
            installed.update().boundaryRevision(), mesh,
            (float) (mesh.originX() - camera.x), (float) (mesh.originY() - camera.y), (float) (mesh.originZ() - camera.z),
            (float) (body.minX - mesh.originX()), (float) (body.minY - mesh.originY()), (float) (body.minZ - mesh.originZ()),
            (float) (body.maxX - mesh.originX()), (float) (body.maxY - mesh.originY()), (float) (body.maxZ - mesh.originZ()),
            window.width, window.height, cameraState.isFirstPerson, purpose, presentation, (Util.getMillis() % 3_600_000L) / 1000f);
    }
}
