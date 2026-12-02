package net.methanium.veiled.infrastructure.acoustic.runtime;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndex;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.server.level.ServerPlayer;

public final class AcousticEditorTools {
    private AcousticEditorTools() {}

    public static VerticalPlayBounds fitVerticalBounds(MapDefinition map, AcousticTopology topology) {
        var grid = topology.grid();
        int lowest = Integer.MAX_VALUE, highest = Integer.MIN_VALUE;
        for (int index = 0; index < grid.cellCount(); index++) {
            if (!map.playArea().contains(grid.xAt(index), grid.zAt(index))) continue;
            var type = grid.typeAt(index);
            if (type == AcousticCellType.AIR || type == AcousticCellType.WATER) continue;
            lowest = Math.min(lowest, grid.yAt(index));
            highest = Math.max(highest, grid.yAt(index));
        }
        var required = VerticalPlayBounds.aroundPositions(map.daySpawn(), map.meetingArea(), map.playerSlots(), map.executionPositions());
        if (lowest == Integer.MAX_VALUE) return required;
        return new VerticalPlayBounds(lowest - VerticalPlayBounds.DEFAULT_MARGIN,
            highest + VerticalPlayBounds.DEFAULT_MARGIN).union(required);
    }

    public static int showRoom(ServerPlayer player, AcousticTopology topology, BlockPos selectedPosition) {
        var grid = topology.grid();
        var rooms = topology.nightRooms();
        int selectedRoom = rooms.roomAtIndex(grid.index(selectedPosition));
        if (selectedRoom == NightRoomIndex.NO_ROOM) throw new IllegalStateException("There is no night room at your position.");
        int rendered = 0;
        for (int y = selectedPosition.getY() - 12; y <= selectedPosition.getY() + 12; y++) {
            for (int z = selectedPosition.getZ() - 12; z <= selectedPosition.getZ() + 12; z++) {
                for (int x = selectedPosition.getX() - 12; x <= selectedPosition.getX() + 12; x++) {
                    int index = grid.index(x, y, z);
                    if (rooms.roomAtIndex(index) != selectedRoom) continue;
                    for (Direction direction : Direction.values()) {
                        int neighbor = grid.neighbor(index, direction);
                        if (rooms.roomAtIndex(neighbor) == selectedRoom
                                && topology.publishedGeometry().canCross(index, neighbor, direction)) continue;
                        int color = neighbor < 0 && direction.getAxis() == Direction.Axis.Y ? 0xAA55FF
                            : grid.typeAt(index) == AcousticCellType.PORTAL ? 0x55FF55 : switch (grid.typeAt(neighbor)) {
                                case ROOM_BORDER -> 0xFFAA00;
                                case PORTAL -> 0x55FF55;
                                default -> 0x55AAFF;
                            };
                        player.connection.send(new ClientboundLevelParticlesPacket(new DustParticleOptions(color, 1.0F),
                            true, false, x + 0.5 + direction.getStepX() * 0.5,
                            y + 0.5 + direction.getStepY() * 0.5, z + 0.5 + direction.getStepZ() * 0.5,
                            0, 0, 0, 0, 1));
                        if (++rendered >= 2048) return rendered;
                    }
                }
            }
        }
        return rendered;
    }
}
