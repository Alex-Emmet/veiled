package net.methanium.veiled.infrastructure.navigation.compilation;

import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.config.model.GameConfigs;
import net.minecraft.core.Direction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class NavigationLadderTest {
    @org.junit.jupiter.api.BeforeAll static void bootstrap() {
        net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest.loadActualClassificationTags();
    }
    private final PositionRegion bottom = target(8.5, 1, 10.5);
    private final PositionRegion top = target(11.5, 7, 8.5);

    private static PositionRegion target(double x, double y, double z) {
        return new PositionRegion(new PositionTarget(new PositionAnchor(x, y, z, 0, 0), .2, .1));
    }

    private CapturedMapGeometry geometry(boolean ladder, boolean ceiling) {
        var states = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) states.set(x, 0, z, Blocks.STONE.defaultBlockState());
        for (int x = 9; x <= 14; x++) for (int z = 6; z <= 10; z++) states.set(x, 6, z, Blocks.STONE.defaultBlockState());
        for (var direction : Direction.Plane.HORIZONTAL) states.set(8 + direction.getStepX(), 3, 8 + direction.getStepZ(), Blocks.STONE.defaultBlockState());
        if (ladder) for (int y = 1; y <= 6; y++) states.set(8, y, 8, Blocks.LADDER.defaultBlockState()
            .setValue(LadderBlock.FACING, y % 2 == 0 ? Direction.NORTH : Direction.EAST));
        if (ceiling) states.set(8, 5, 8, Blocks.STONE.defaultBlockState());
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "ladder", "Ladder", "ladder", new CircularPlayArea(8, 8, 6),
            new VerticalPlayBounds(0, 14), bottom, List.of(new PlayerSlot(top, bottom)), List.of(), GameConfigs.standard(), 1, null);
        return new CapturedMapGeometry(map, Map.of(SectionPos.asLong(0, 0, 0), new AcousticSectionSnapshot(states)));
    }

    private CapturedMapGeometry cappedTower(BlockState cap) {
        var geometry = geometry(true, false);
        var states = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        geometry.sections().values().iterator().next().forEachState(states::set);
        states.set(8, 6, 8, cap);
        return new CapturedMapGeometry(geometry.definition(), Map.of(SectionPos.asLong(0, 0, 0), new AcousticSectionSnapshot(states)));
    }

    @Test void trapdoorCapsContinueLadderClimbingAndRetainPortalPermissions() {
        for (var facing : Direction.Plane.HORIZONTAL) for (boolean open : List.of(false, true)) {
            var geometry = cappedTower(Blocks.OAK_TRAPDOOR.defaultBlockState()
                .setValue(TrapDoorBlock.OPEN, open).setValue(TrapDoorBlock.FACING, facing));
            var graph = NavigationGraphCompiler.compile(geometry);
            var evaluator = new WalkabilityEvaluator(new NavigationCollisionSnapshot(geometry), .6, 1.8);
            assertTrue(evaluator.climbing(new Vec3(8.5, 6.5, 8.5)));
            assertTrue(graph.nodes().stream().anyMatch(node -> node.kind() == NavigationNodeKind.LADDER && node.position().y == 7));
            int portal = graph.portals().indexOf(new BlockPos(8, 6, 8));
            assertTrue(portal >= 0);
            var prepared = PreparedNavigationGraph.build(graph);
            var access = new NavigationAccessSnapshot(1, true, Set.of());
            int start = prepared.spatialIndex().nearest(graph, new Vec3(bottom.x(), bottom.y(), bottom.z()), NavigationObstacles.EMPTY);
            var planner = new DStarLitePlanner(prepared, top, start, access);
            var result = assertInstanceOf(NavigationSearchResult.Found.class, planner.repairAndExtract(100000));
            assertTrue(result.plan().edges().stream().anyMatch(edge -> edge.traversal() == TraversalType.CLIMB && edge.portals().contains(portal)));
            assertTrue(evaluator.valid(result.route(), result.route().waypoints().getFirst()));
            var blocked = new NavigationAccessSnapshot(2, true, Set.of(portal));
            planner.access(blocked, NavigationPortalEdgeIndex.build(graph).affected(access, blocked));
            assertInstanceOf(NavigationSearchResult.Unreachable.class, planner.repairAndExtract(100000));
        }
    }

    @Test void closedIronAndStandaloneTrapdoorsDoNotCreateClimbingVolumes() {
        assertThrows(net.methanium.veiled.map.validation.MapCompilationException.class,
            () -> NavigationGraphCompiler.compile(cappedTower(Blocks.IRON_TRAPDOOR.defaultBlockState())));
        var openIron = cappedTower(Blocks.IRON_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN, true));
        assertDoesNotThrow(() -> NavigationGraphCompiler.compile(openIron));
        assertFalse(NavigationBlockPolicy.climbable(Blocks.OAK_TRAPDOOR.defaultBlockState(), Blocks.AIR.defaultBlockState()));
    }

    @Test void fullBlockLadderConnectsBothFloorsAndEveryIntermediateExit() throws Exception {
        var geometry = geometry(true, false);
        var graph = NavigationGraphCompiler.compile(geometry);
        var evaluator = new WalkabilityEvaluator(new NavigationCollisionSnapshot(geometry), .6, 1.8);
        assertTrue(graph.nodes().stream().anyMatch(node -> node.kind() == NavigationNodeKind.LADDER && !evaluator.standing(node.position())));
        var pathfinder = new NavigationGraphPathfinder();
        var access = new NavigationAccessSnapshot(1, true, Set.of());
        for (var pair : List.of(List.of(bottom, top), List.of(top, bottom))) {
            var from = pair.getFirst();
            var route = pathfinder.find(graph, access, new Vec3(from.x(), from.y(), from.z()), pair.getLast());
            assertFalse(route.waypoints().isEmpty());
            assertTrue(route.segments().contains(TraversalType.CLIMB));
            assertTrue(evaluator.valid(route, route.waypoints().getFirst()), route.toString());
        }
        for (var direction : Direction.Plane.HORIZONTAL) {
            var exit = target(8.5 + direction.getStepX(), 4, 8.5 + direction.getStepZ());
            var route = pathfinder.find(graph, access, new Vec3(bottom.x(), bottom.y(), bottom.z()), exit);
            assertFalse(route.waypoints().isEmpty(), direction.toString());
            assertTrue(route.segments().contains(TraversalType.CLIMB));
            assertFalse(pathfinder.find(graph, access, new Vec3(exit.x(), exit.y(), exit.z()), bottom).waypoints().isEmpty());
        }
        try (var decoded = NavigationArtifactCodec.decode(NavigationArtifactCodec.encode(graph))) {
            assertEquals(graph, decoded.graph());
        }
        for (var edges : graph.adjacency()) for (var edge : edges)
            assertTrue(edge.cost() >= graph.nodes().get(edge.from()).position().distanceTo(graph.nodes().get(edge.to()).position()));
    }

    @Test void unsupportedFloorsRemainUnreachableWithoutLaddersOrThroughSolidCeilings() {
        assertThrows(net.methanium.veiled.map.validation.MapCompilationException.class,
            () -> NavigationGraphCompiler.compile(geometry(false, false)));
        assertThrows(net.methanium.veiled.map.validation.MapCompilationException.class,
            () -> NavigationGraphCompiler.compile(geometry(true, true)));
    }

    @Test void climbCannotFloatOutsideALadderOrCrossWalls() {
        var geometry = geometry(true, false);
        var evaluator = new WalkabilityEvaluator(new NavigationCollisionSnapshot(geometry), .6, 1.8);
        assertTrue(evaluator.climb(new Vec3(8.5, 2, 8.5), new Vec3(8.5, 3, 8.5)).isPresent());
        assertTrue(evaluator.climb(new Vec3(8.5, 4, 8.5), new Vec3(9.5, 4, 8.5)).isPresent());
        assertTrue(evaluator.climb(new Vec3(8.5, 2, 8.5), new Vec3(9.5, 2, 8.5)).isEmpty());
        assertTrue(evaluator.climb(new Vec3(8.5, 3, 8.5), new Vec3(9.5, 3, 8.5)).isEmpty());
    }

    @Test void originSelectionUsesLadderNodesOnlyWhenClimbing() {
        var graph = NavigationGraphCompiler.compile(geometry(true, false));
        var index = NavigationSpatialIndex.build(graph);
        int climbing = index.nearest(graph, new Vec3(8.5, 2.5, 8.5), NavigationObstacles.EMPTY, true);
        assertTrue(climbing >= 0);
        assertEquals(NavigationNodeKind.LADDER, graph.nodes().get(climbing).kind());
        int grounded = index.nearest(graph, new Vec3(8.5, 1, 8.5), NavigationObstacles.EMPTY);
        assertTrue(grounded >= 0);
        assertEquals(NavigationNodeKind.GROUND, graph.nodes().get(grounded).kind());
    }
}
