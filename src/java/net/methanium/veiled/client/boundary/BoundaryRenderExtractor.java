package net.methanium.veiled.client.boundary;

import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.methanium.veiled.client.photography.CapturePurpose;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.config.model.BoundaryPresentationSettings;
import net.methanium.veiled.client.presentation.GuidanceAppearance;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.position.boundary.BoundaryCompiler;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.position.boundary.BoundaryReason;
import net.methanium.veiled.position.boundary.BoundaryVolume;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.position.boundary.VerticalPolicy;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Util;
import net.minecraft.world.phys.AABB;

// Snapshots the accepted boundary, player body, presentation settings, camera and capture purpose for one view.
final class BoundaryRenderExtractor {
    private static final BoundaryMeshCache meshes = new BoundaryMeshCache();
    private static final BoundaryMeshCache destinations = new BoundaryMeshCache();
    private static final BoundaryPresentationSettings presentation = GuidanceAppearance.SETTINGS;
    private static GuidanceTarget destination;
    private static ClientLevel destinationLevel;
    private static CompiledMovementPlan destinationPlan;
    private static BoundaryRenderIndex destinationIndex;

    private BoundaryRenderExtractor() {}

    static void clearMesh() { meshes.clear(); }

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
        return frame(context, purpose, installed.update().contextId(), installed.update().boundaryRevision(), mesh, body, false);
    }

    static BoundaryRenderFrame extractDestination(LevelExtractionContext context, CapturePurpose purpose) {
        if (purpose.omitsGuidance()) return null;
        var client = Minecraft.getInstance();
        var player = client.player;
        var spatial = ClientSpatialState.context();
        var target = ClientSpatialState.target();
        var level = context.level();
        if (target != destination) {
            destinations.clear();
            destination = target;
            destinationLevel = target == null ? null : level;
            destinationPlan = null;
            destinationIndex = null;
        }
        if (player == null || player.isSpectator() || target == null || level != client.level || level != destinationLevel || spatial == null
                || !spatial.dimension().equals(level.dimension().identifier().toString())) return null;

        boolean match = spatial.kind() == SpatialContextKind.MATCH;
        String id = target.targetId();
        if (match && id.equals("RETURN_HOME.HOUSE")) return null;
        boolean meeting = match && id.equals("MEETING.area");
        var location = target.destination();
        var anchor = location.anchor();
        var body = player.getBoundingBox();
        if (meeting ? location.horizontalRegion().contains(player.getX(), player.getZ())
                : location.contains(player.getX(), player.getY(), player.getZ())) return null;

        double radius = location.horizontalRadius();
        double centerDistance = Math.hypot(player.getX() - anchor.x(), player.getZ() - anchor.z());
        if (Math.abs(centerDistance - radius) > BoundaryMaterial.DESTINATION_FAR_DISTANCE + body.getXsize()) return null;

        var installed = ClientBoundaryState.collisionPlan(spatial, spatial.dimension());
        var contract = installed != null && match ? installed.contract() : BoundaryGeometryContract.V2;
        if (destinationPlan == null || !destinationPlan.contract().equals(contract)) {
            var reason = meeting ? BoundaryReason.MEETING : match && id.equals("MEETING.MEETING_SEAT")
                ? BoundaryReason.SEAT : match && id.equals("MEETING.EXECUTION_SLOT") ? BoundaryReason.EXECUTION : BoundaryReason.MAP;
            var vertical = meeting ? new VerticalPolicy.Unbounded()
                : new VerticalPolicy.SolidBand(anchor.y() - location.verticalTolerance(), anchor.y() + location.verticalTolerance());
            var volume = new BoundaryVolume("destination", reason, new CircularPlayArea(anchor.x(), anchor.z(), radius), vertical);
            destinationPlan = BoundaryCompiler.forContract(contract).compile(List.of(volume));
            destinationIndex = BoundaryGeometryContract.V2.equals(contract) ? BoundaryRenderIndex.build(destinationPlan) : null;
        }
        var mesh = destinations.mesh(destinationPlan, destinationIndex, presentation.textureScale(), body, BoundaryMaterial.DESTINATION_FAR_DISTANCE);
        return mesh == null ? null : frame(context, purpose, target.contextId(), target.targetRevision(), mesh, body, meeting);
    }

    private static BoundaryRenderFrame frame(LevelExtractionContext context, CapturePurpose purpose,
            SpatialContextId contextId, long revision, BoundaryMeshCache.Mesh mesh, AABB body, boolean fadeFromFeet) {
        var cameraState = context.levelState().cameraRenderState;
        var camera = cameraState.pos;
        var window = context.gameRenderer().gameRenderState().windowRenderState;
        return new BoundaryRenderFrame(contextId, ClientSpatialState.connectionEpoch(), revision, mesh,
            (float) (mesh.originX() - camera.x), (float) (mesh.originY() - camera.y), (float) (mesh.originZ() - camera.z),
            (float) (body.minX - mesh.originX()), (float) (body.minY - mesh.originY()), (float) (body.minZ - mesh.originZ()),
            (float) (body.maxX - mesh.originX()), (float) (body.maxY - mesh.originY()), (float) (body.maxZ - mesh.originZ()),
            window.width, window.height, cameraState.isFirstPerson, fadeFromFeet, purpose, presentation, (Util.getMillis() % 3_600_000L) / 1000f);
    }
}
