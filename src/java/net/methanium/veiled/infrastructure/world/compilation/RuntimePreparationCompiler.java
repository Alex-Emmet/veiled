package net.methanium.veiled.infrastructure.world.compilation;

import java.util.Set;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalGeometryValidator;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.position.RuntimePositionPlanBuilder;
import net.methanium.veiled.position.boundary.BoundaryCompiler;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.position.boundary.CompiledBoundaryVolume;
import net.methanium.veiled.server.spatial.PlayerMovementPlan;

public final class RuntimePreparationCompiler {
    public record Plan(RuntimePositionPlan positions, MatchPortalGeometryValidator.Plan portals, CompiledBoundaryVolume boundary) {}

    private RuntimePreparationCompiler() {}

    public static Plan compile(MapDefinition definition, AcousticTopology topology) throws Exception {
        var positions = PerformanceTimer.measure(PerformanceStage.POSITION_PLAN_BUILD,
            () -> new RuntimePositionPlanBuilder().build(definition, topology));
        var houseRooms = Set.copyOf(positions.houseRooms().values());
        var boundary = compileBoundary(definition);
        return new Plan(positions, MatchPortalGeometryValidator.plan(topology, houseRooms), boundary);
    }

    static boolean hasBoundary(MapDefinition definition) {
        return definition.playArea() != null && definition.boundaryContract().equals(BoundaryGeometryContract.V2);
    }

    static CompiledBoundaryVolume compileBoundary(MapDefinition definition) {
        return hasBoundary(definition)
            ? BoundaryCompiler.forContract(definition.boundaryContract()).compile(PlayerMovementPlan.mapVolume(definition)) : null;
    }
}
