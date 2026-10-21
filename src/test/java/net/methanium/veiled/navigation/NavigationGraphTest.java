package net.methanium.veiled.navigation;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.phys.Vec3;
import net.methanium.veiled.acoustic.AcousticSectionSnapshot;
import net.methanium.veiled.map.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NavigationGraphTest {
    @org.junit.jupiter.api.BeforeAll static void bootstrap() {
        net.methanium.veiled.acoustic.AcousticClassifierTest.loadActualClassificationTags();
    }
    private static NavigationGraph simple() {
        var a = new NavigationNode(0, new Vec3(0, 1, 0));
        var b = new NavigationNode(1, new Vec3(1, 1, 0));
        var c = new NavigationNode(2, new Vec3(1, 5, 0));
        return new NavigationGraph(7, NavigationGraph.STANDARD_PLAYER, List.of(a, b, c),
            List.of(List.of(new NavigationEdge(0, 1, 1, List.of(b.position()), List.of(0))), List.of(), List.of()), List.of(BlockPos.ZERO));
    }
    @Test void directedAccessAndMultipleFloorsRemainDistinct() {
        var graph = simple(); var finder = new NavigationGraphPathfinder();
        var target = new PositionRegion(1, 1, 0, 0, 0, .1);
        var allowed = new NavigationAccessSnapshot(1, true, Set.of());
        assertFalse(finder.find(graph, allowed, new Vec3(0, 1, 0), target).waypoints().isEmpty());
        assertTrue(finder.find(graph, new NavigationAccessSnapshot(2, true, Set.of(0)), new Vec3(0, 1, 0), target).waypoints().isEmpty());
        assertTrue(finder.find(graph, allowed, new Vec3(1, 1, 0), new PositionRegion(0, 1, 0, 0, 0, .1)).waypoints().isEmpty());
        assertTrue(finder.find(graph, allowed, new Vec3(0, 1, 0), new PositionRegion(1, 5, 0, 0, 0, .1)).waypoints().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> NavigationGraphValidator.validateDestinations(graph,
            List.of(new PositionRegion(0, 1, 0, 0, 0, .1), target)));
    }
    @Test void artifactRoundTripChecksumAndBounds() throws Exception {
        var graph = simple();
        byte[] bytes = NavigationArtifactCodec.encode(graph);
        assertEquals(graph, NavigationArtifactCodec.decode(bytes));
        bytes[bytes.length / 2] ^= 1;
        assertThrows(java.io.IOException.class, () -> NavigationArtifactCodec.decode(bytes));
        assertThrows(java.io.IOException.class, () -> NavigationArtifactCodec.decode(new byte[4]));
        assertThrows(IllegalArgumentException.class, () -> new NavigationGraph(1, "unknown-profile", List.of(), List.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new NavigationGraph(1, NavigationGraph.STANDARD_PLAYER,
            List.of(new NavigationNode(0, Vec3.ZERO)), List.of(List.of(new NavigationEdge(0, 99, 1, List.of(Vec3.ZERO), List.of()))), List.of()));
    }
    @Test void fragmentsAllowReorderingAndIdenticalDuplicatesButRejectConflictsAndLoss() {
        byte[] first = new byte[16384], last = new byte[] {42};
        var assembler = new NavigationFragmentAssembler(16385, 2);
        assertFalse(assembler.accept(1, last));
        assertFalse(assembler.accept(1, last));
        assertThrows(IllegalStateException.class, assembler::finish);
        assertThrows(IllegalArgumentException.class, () -> assembler.accept(1, new byte[] {43}));
        assertThrows(IllegalArgumentException.class, () -> assembler.accept(0, last));
        assertTrue(assembler.accept(0, first));
        assertEquals(42, assembler.finish()[16384]);
        assertThrows(IllegalArgumentException.class, () -> new NavigationFragmentAssembler(Integer.MAX_VALUE, Integer.MAX_VALUE));
    }
    @Test void snapshotCompilationReusesWalkabilityForSlabsHazardsAndDetachedGeometry() {
        var palette = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) palette.set(x, 4, z, Blocks.STONE.defaultBlockState());
        palette.set(8, 5, 8, Blocks.OAK_SLAB.defaultBlockState());
        palette.set(7, 4, 8, Blocks.MAGMA_BLOCK.defaultBlockState());
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "graph", "Graph", "graph", new CircularPlayArea(8, 8, 4),
            new VerticalPlayBounds(0, 12), new PositionRegion(6, 5, 8, 0, 0, .2), List.of(), List.of(),
            net.methanium.veiled.config.GameConfigs.standard(), 7, null);
        var geometry = new CapturedMapGeometry(map, Map.of(SectionPos.asLong(0, 0, 0), new AcousticSectionSnapshot(palette)));
        palette.set(8, 5, 8, Blocks.BEDROCK.defaultBlockState());
        var graph = NavigationGraphCompiler.compile(geometry);
        assertTrue(graph.nodes().stream().anyMatch(node -> node.position().equals(new Vec3(8.5, 5.5, 8.5))));
        assertFalse(graph.nodes().stream().anyMatch(node -> node.position().equals(new Vec3(7.5, 5, 8.5))));
        var target = new PositionRegion(9, 5, 8, 0, 0, .2);
        var evaluator = new WalkabilityEvaluator(new NavigationCollisionSnapshot(geometry), .6, 1.8);
        var reference = new AStarPathfinder(NavigationSettings.defaults()).find(evaluator, new Vec3(6, 5, 8), target);
        var route = new NavigationGraphPathfinder().find(graph, new NavigationAccessSnapshot(1, true, Set.of()), new Vec3(6, 5, 8), target);
        assertEquals(reference.waypoints().isEmpty(), route.waypoints().isEmpty());
        assertFalse(route.waypoints().isEmpty());
        assertTrue(evaluator.valid(route, route.waypoints().getFirst()));
    }
}
