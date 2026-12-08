package net.methanium.veiled.map;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.map.validation.MapWorldValidationJob;
import net.methanium.veiled.map.validation.MapWorldValidator;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.server.connection.MinecraftPlayerAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class MapWorldPlacementGameTests {
    @GameTest
    public void exactTargetsRejectTheSurfaceThatArrivalGuidanceCanUse(GameTestHelper helper) {
        BlockPos floor = stoneFloor(helper);
        helper.getLevel().setBlockAndUpdate(floor.above(), Blocks.STONE.defaultBlockState());
        var blocked = anchor(floor, .5, 1, .5);
        var arrival = new NamedLocation("nearby", "test.nearby", blocked);
        var spatial = new SpatialMetadata(List.of(arrival), List.of());
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "placement", "Placement", "placement",
            new CircularPlayArea(blocked.x(), blocked.z(), 5), null, blocked, List.of(new PlayerSlot(blocked, blocked)),
            List.of(blocked), GameConfigs.standard(), 1, blocked, null, 1, MapKind.MATCH, spatial);

        var issues = issues(helper, map);
        helper.assertTrue(issues.stream().allMatch(issue -> issue.code().equals("map.world.obstructed")), issues.toString());
        helper.assertTrue(issues.stream().map(ValidationIssue::path).toList().equals(List.of(
            "daySpawn", "meetingArea", "playerSlots[0].house", "playerSlots[0].meetingSeat", "executionPositions[0]")),
            "Each teleport anchor must reject the obstruction while the named arrival target accepts the surface above");
        helper.succeed();
    }

    @GameTest
    public void standingRequiresGroundAndRejectsHazardsAndFluids(GameTestHelper helper) {
        BlockPos floor = stoneFloor(helper);
        assertProblem(helper, anchor(floor, .5, 2, .5), "ground_missing");
        var tooHigh = new PositionRegion(floor.getX() + .5, helper.getLevel().getMaxY(), floor.getZ() + .5, 0, 0, 1);
        assertProblem(helper, tooHigh, "height");

        var standing = anchor(floor, .5, 1, .5);
        var level = helper.getLevel();
        level.setBlockAndUpdate(floor.above(), Blocks.WATER.defaultBlockState());
        assertProblem(helper, standing, "fluid");
        level.setBlockAndUpdate(floor.above(), Blocks.LAVA.defaultBlockState());
        assertProblem(helper, standing, "lava");

        level.setBlockAndUpdate(floor.above(), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(floor, Blocks.MAGMA_BLOCK.defaultBlockState());
        assertProblem(helper, standing, "hazard");
        helper.succeed();
    }

    @GameTest
    public void transientEntityCannotSupplyGroundForATeleportAnchor(GameTestHelper helper) {
        var boat = helper.spawn(EntityTypes.OAK_BOAT, new BlockPos(1, 3, 1));
        try {
            double deck = boat.getBoundingBox().maxY + .02;
            var standing = new PositionRegion(boat.getX(), deck, boat.getZ(), 0, 0, 1);
            var body = new AABB(standing.x() - .3, deck, standing.z() - .3, standing.x() + .3, deck + 1.8, standing.z() + .3);
            var support = body.setMinY(deck + .01).move(0, -.11, 0);
            var level = helper.getLevel();
            helper.assertTrue(level.noCollision(body) && level.noBlockCollision(null, support),
                "The standing body and the terrain under it must be clear");
            helper.assertFalse(level.noCollision(support), "The entity must intersect the support probe");
            assertProblem(helper, standing, "ground_missing");
        } finally {
            boat.discard();
        }
        helper.succeed();
    }

    @GameTest
    public void supportedShapesAndEdgesKeepTheExactTeleportPose(GameTestHelper helper) {
        BlockPos floor = stoneFloor(helper);
        var level = helper.getLevel();
        level.setBlockAndUpdate(floor.east(), Blocks.AIR.defaultBlockState());
        MapWorldValidator.requireSafeStanding(level, anchor(floor, 1.25, 1, .5));
        assertProblem(helper, anchor(floor, 1.31, 1, .5), "ground_missing");

        level.setBlockAndUpdate(floor, Blocks.STONE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
        MapWorldValidator.requireSafeStanding(level, anchor(floor, .5, 1, .25));
        level.setBlockAndUpdate(floor, Blocks.STONE_SLAB.defaultBlockState());
        assertProblem(helper, anchor(floor, .5, 1, .5), "ground_missing");
        assertProblem(helper, anchor(floor, .5, .495, .5), "obstructed");
        var slab = anchor(floor, .5, .5, .5);
        helper.assertTrue(issues(helper, lobby(slab)).isEmpty(), "The slab surface must be accepted at its actual height");
        MapWorldValidator.requireSafeStanding(level, slab);

        var player = helper.makeMockServerPlayerInLevel();
        try {
            MinecraftPlayerAdapter.teleport(player, level, slab);
            helper.assertTrue(player.level() == level && player.position().equals(new Vec3(slab.x(), slab.y(), slab.z())),
                "The adapter must place the player at the validated pose");
            helper.succeed();
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
    }

    @GameTest
    public void doorCollisionBlocksOnlyTheExactStandingSpaceItOccupies(GameTestHelper helper) {
        BlockPos floor = stoneFloor(helper);
        var level = helper.getLevel();
        var closed = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.WEST);
        var block = floor.above();
        level.setBlock(block, closed, Block.UPDATE_CLIENTS);
        level.setBlock(block.above(), closed.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), Block.UPDATE_CLIENTS);
        var shape = closed.getCollisionShape(level, block).bounds().getCenter();
        var standing = anchor(floor, shape.x, 1, shape.z);
        assertProblem(helper, standing, "obstructed");

        var open = closed.setValue(DoorBlock.OPEN, true);
        level.setBlock(block, open, Block.UPDATE_CLIENTS);
        level.setBlock(block.above(), open.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), Block.UPDATE_CLIENTS);
        helper.assertTrue(issues(helper, lobby(standing)).isEmpty(), "The same standing space clears the open door");
        helper.succeed();
    }

    @GameTest
    public void standingProbeDoesNotLoadAnUnavailableNeighbor(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(BlockPos.ZERO);
        int x = origin.getX() >> 4;
        int z = origin.getZ() >> 4;
        var chunks = level.getChunkSource();
        int edge = x;
        while (edge < x + 64 && chunks.getChunkNow(edge + 1, z) != null) edge++;

        helper.assertTrue(chunks.getChunkNow(edge, z) != null && chunks.getChunkNow(edge + 1, z) == null,
            "Expected a loaded anchor chunk beside an unloaded chunk");
        var boundary = new PositionRegion(edge * 16 + 15, origin.getY() + 2, z * 16 + 8, 0, 0, 1);
        assertProblem(helper, boundary, "chunk_unloaded");
        helper.assertTrue(chunks.getChunkNow(edge + 1, z) == null, "Validation must leave the neighboring chunk unloaded");
        helper.succeed();
    }

    @GameTest
    public void aFullTicketDoesNotMakeAnUnfinishedChunkReadyForValidation(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(BlockPos.ZERO);
        var position = new ChunkPos((origin.getX() >> 4) + 128, (origin.getZ() >> 4) + 128);
        var chunks = level.getChunkSource();
        var load = chunks.addTicketAndLoadWithRadius(TicketType.PLAYER_LOADING, position, 0);
        try {
            helper.assertTrue(chunks.hasChunk(position.x(), position.z()) && !load.isDone(),
                "The full ticket must be present before its chunk is loaded");
            var standing = new PositionRegion(position.getMiddleBlockX(), origin.getY() + 2, position.getMiddleBlockZ(), 0, 0, 1);
            assertProblem(helper, standing, "chunk_unloaded");
            helper.assertFalse(load.isDone(), "Validation must return without waiting for generation");
        } finally {
            chunks.removeTicketWithRadius(TicketType.PLAYER_LOADING, position, 0);
        }
        helper.succeed();
    }

    private static BlockPos stoneFloor(GameTestHelper helper) {
        BlockPos floor = helper.absolutePos(new BlockPos(1, 1, 1));
        helper.getLevel().setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
        return floor;
    }

    private static PositionRegion anchor(BlockPos floor, double x, double y, double z) {
        return new PositionRegion(floor.getX() + x, floor.getY() + y, floor.getZ() + z, 0, 0, 1);
    }

    private static MapDefinition lobby(PositionRegion anchor) {
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "placement", "Placement", "placement",
            new CircularPlayArea(anchor.x(), anchor.z(), 5), null, anchor, List.of(), List.of(),
            GameConfigs.standard(), 1, null, null, 1, MapKind.LOBBY, SpatialMetadata.EMPTY);
    }

    private static List<ValidationIssue> issues(GameTestHelper helper, MapDefinition map) {
        var job = new MapWorldValidationJob(helper.getLevel(), map, new MapWorldValidationJob.Identity("placement", 1, 1));
        job.step(new WorldWorkBudget(() -> 0L, 1, 16, 1));
        return job.report().issues();
    }

    private static void assertProblem(GameTestHelper helper, PositionRegion standing, String problem) {
        var issues = issues(helper, lobby(standing));
        helper.assertTrue(issues.size() == 1 && issues.getFirst().code().equals("map.world." + problem),
            "Expected " + problem + " at the exact ground position, got " + issues);
    }
}
