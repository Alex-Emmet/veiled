package net.methanium.veiled.client.boundary;

import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.methanium.veiled.client.photography.CapturePurpose;
import net.methanium.veiled.client.presentation.GuidanceAppearance;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.config.model.BoundaryPresentationSettings;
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

    static BoundaryRenderFrame extract(LevelExtractionContext context, CapturePurpose purpose, double lineReach,
            List<BoundaryCrossings.Segment> line) {
        var client = Minecraft.getInstance();
        var player = client.player;
        var installed = ClientBoundaryState.installed().orElse(null);
        // Panorama views never inherit the player's boundary state.
        if (player == null || installed == null || player.isSpectator() || context.level() != client.level || purpose.panorama()) return null;
        var plan = ClientBoundaryState.collisionPlan(ClientSpatialState.context(), context.level().dimension().identifier().toString());
        if (plan == null || plan.volumes().isEmpty()) return null;
        // Proximity follows the physical body, never the camera, so a third-person camera cannot reveal a distant wall.
        var body = player.getBoundingBox();
        var view = meshes.view(plan, ClientBoundaryTransfer.renderIndex(plan), presentation.textureScale(),
            body, Math.max(BoundaryMaterial.OUTER_FAR_DISTANCE, lineReach), context.level(), BoundaryMaterial.OUTER_FAR_DISTANCE, line, false,
            context.levelState().cameraRenderState.pos);
        return view == null ? null : frame(context, purpose, installed.update().contextId(), installed.update().boundaryRevision(),
            view, body, false, false);
    }

    static BoundaryRenderFrame extractDestination(LevelExtractionContext context, CapturePurpose purpose, double lineReach,
            List<BoundaryCrossings.Segment> line) {
        if (purpose.omitsGuidance()) return null;
        var client = Minecraft.getInstance();
        var player = client.player;
        var spatial = ClientSpatialState.context();
        var target = ClientSpatialState.target();
        var level = context.level();
        if (target != destination || level != destinationLevel) {
            destinations.clear();
            destination = target;
            destinationLevel = level;
            destinationPlan = null;
            destinationIndex = null;
        }
        if (player == null || player.isSpectator() || target == null || level != client.level || spatial == null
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
        double gap = Math.abs(centerDistance - radius) - body.getXsize();
        double extent = Math.max(BoundaryMaterial.DESTINATION_FAR_DISTANCE, lineReach);
        if (gap > extent) return null;

        var installed = ClientBoundaryState.collisionPlan(spatial, spatial.dimension());
        var contract = installed != null && match ? installed.contract() : BoundaryGeometryContract.V2;
        if (destinationPlan == null || !destinationPlan.contract().equals(contract)) {
            var reason = meeting ? BoundaryReason.MEETING : match && id.equals("MEETING.MEETING_SEAT")
                ? BoundaryReason.SEAT : match && id.equals("MEETING.EXECUTION_SLOT") ? BoundaryReason.EXECUTION : BoundaryReason.MAP;
            var vertical = meeting ? new VerticalPolicy.Unbounded()
                : new VerticalPolicy.SolidBand(anchor.y() - location.verticalTolerance(),
                    anchor.y() + (reason == BoundaryReason.SEAT ? Math.max(location.verticalTolerance(), BoundaryMaterial.SEAT_RING_HEIGHT)
                        : location.verticalTolerance()));
            var volume = new BoundaryVolume("destination", reason, new CircularPlayArea(anchor.x(), anchor.z(), radius), vertical);
            destinationPlan = BoundaryCompiler.forContract(contract).compile(List.of(volume));
            destinationIndex = BoundaryGeometryContract.V2.equals(contract) ? BoundaryRenderIndex.build(destinationPlan) : null;
        }
        var view = destinations.view(destinationPlan, destinationIndex, presentation.textureScale(), body, extent,
            level, BoundaryMaterial.DESTINATION_FAR_DISTANCE, line, true,
            context.levelState().cameraRenderState.pos);
        return view == null ? null : frame(context, purpose, target.contextId(), target.targetRevision(), view, body, meeting,
            gap > BoundaryMaterial.DESTINATION_FAR_DISTANCE);
    }

    private static BoundaryRenderFrame frame(LevelExtractionContext context, CapturePurpose purpose,
            SpatialContextId contextId, long revision, BoundaryMeshCache.View view, AABB body, boolean fadeFromFeet, boolean distant) {
        var mesh = view.mesh();
        var cameraState = context.levelState().cameraRenderState;
        var camera = cameraState.pos;
        var window = context.gameRenderer().gameRenderState().windowRenderState;
        return new BoundaryRenderFrame(contextId, ClientSpatialState.connectionEpoch(), revision, mesh,
            (float) (mesh.originX() - camera.x), (float) (mesh.originY() - camera.y), (float) (mesh.originZ() - camera.z),
            (float) (body.minX - mesh.originX()), (float) (body.minY - mesh.originY()), (float) (body.minZ - mesh.originZ()),
            (float) (body.maxX - mesh.originX()), (float) (body.maxY - mesh.originY()), (float) (body.maxZ - mesh.originZ()),
            window.width, window.height, cameraState.isFirstPerson, fadeFromFeet, distant, view.crossings(), purpose, presentation,
            (Util.getMillis() % 3_600_000L) / 1000f);
    }
}
