package net.methanium.veiled.infrastructure.world;

import java.util.List;
import net.methanium.veiled.block.VeiledBlocks;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

public record PublishedArenaFixture(MapDefinition definition, BlockPos entrance, BlockPos marker) {
    public static PublishedArenaFixture build(ServerLevel level, PositionRegion spawn, String id, String displayName) {
        var houseBlock = BlockPos.containing(spawn.x(), spawn.y(), spawn.z());
        for (var block : BlockPos.betweenClosed(houseBlock.offset(-5, -1, -5), houseBlock.offset(5, -1, 5))) {
            level.setBlockAndUpdate(block, Blocks.STONE.defaultBlockState());
        }
        for (var block : BlockPos.betweenClosed(houseBlock.offset(-2, 0, -2), houseBlock.offset(2, 2, 2))) {
            if (block.getY() == houseBlock.getY() + 2 || Math.abs(block.getX() - houseBlock.getX()) == 2
                    || Math.abs(block.getZ() - houseBlock.getZ()) == 2) {
                level.setBlockAndUpdate(block, Blocks.STONE.defaultBlockState());
            }
        }
        var entrance = houseBlock.east(2);
        var border = VeiledBlocks.ROOM_BORDER.defaultBlockState();
        level.setBlockAndUpdate(entrance, border);
        level.setBlockAndUpdate(entrance.above(), border);
        var marker = houseBlock.below();
        level.setBlockAndUpdate(marker, Blocks.GOLD_BLOCK.defaultBlockState());

        var house = new PositionRegion(spawn.x(), spawn.y(), spawn.z(), 0, 0, .25);
        var seat = new PositionRegion(spawn.x() + 3, spawn.y(), spawn.z(), 0, 0, .25);
        var execution = new PositionRegion(seat.x(), seat.y(), seat.z() + 1, 0, 0, .25);
        var meeting = new PositionRegion(seat.x(), seat.y(), seat.z() + .5, 0, 0, 1.5);
        var definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, displayName, id,
            new CircularPlayArea(spawn.x(), spawn.z(), 5), new VerticalPlayBounds(houseBlock.getY() - 3, houseBlock.getY() + 4),
            seat, List.of(new PlayerSlot(house, seat)), List.of(execution), GameConfigs.standard(), 1, meeting);
        return new PublishedArenaFixture(definition, entrance, marker);
    }
}
