package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticTraversal;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcousticDeviceProjectionTest {
    @Test
    void captureAndPlaybackApplyTheDestinationPenaltyInTheirOwnDirection() {
        var grid = AcousticTestGrid.line(30, AcousticCellType.AIR);
        var border = new BlockPos(30, 0, 0);
        AcousticTestGrid.set(grid, border, AcousticCellType.ROOM_BORDER);
        var topology = AcousticTestGrid.topology(grid);
        var portals = new PortalStateTracker(List.of(), ignored -> PortalRuntimeState.invalid());
        var loaded = Set.of(ChunkPos.pack(0, 0), ChunkPos.pack(1, 0));
        var traversal = new IndexedAcousticTraversal(topology, portals, loaded);
        var devices = new AcousticDeviceProjection(topology, Runnable::run);
        var atStart = UUID.randomUUID();
        var atBorder = UUID.randomUUID();
        var participant = UUID.randomUUID();
        var endpoints = Map.of(atStart, BlockPos.ZERO, atBorder, border);
        Runnable invalidate = () -> {};
        try {
            var locations = Map.of(participant, new AcousticLocation(border, AcousticMedium.AIR));
            var participants = Set.of(participant);
            assertTrue(devices.project(endpoints, invalidate, participants, locations, loaded, portals, traversal).isEmpty());

            var atFirstPosition = devices.project(endpoints, invalidate, participants, locations, loaded, portals, traversal);
            assertEquals(new AcousticDeviceAudience(participants, Set.of()), atFirstPosition.get(atStart));
            assertEquals(new AcousticDeviceAudience(participants, participants), atFirstPosition.get(atBorder));

            var moved = Map.of(participant, new AcousticLocation(BlockPos.ZERO, AcousticMedium.AIR));
            var atSecondPosition = devices.project(endpoints, invalidate, participants, moved, loaded, portals, traversal);
            assertEquals(new AcousticDeviceAudience(Set.of(), participants), atSecondPosition.get(atBorder));
        } finally {
            devices.release();
        }
    }
}
