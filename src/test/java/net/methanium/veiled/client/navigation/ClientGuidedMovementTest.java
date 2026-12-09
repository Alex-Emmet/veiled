package net.methanium.veiled.client.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyCursor.Verification;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

// The observe scene's ladder: a north-facing ladder from the mezzanine at y=4 to a lookout floor at y=8 north of it.
class ClientGuidedMovementTest {
    private static final ClientGuidedMovement MOVEMENT = movement();

    @Test
    void momentumAboveTheLadderTopLandsOnTheExitFloor() {
        // Real input climbed from 7.948 to 8.066 in one tick, then drifted north and landed on the lookout.
        var points = List.of(new Vec3(18.499, 7.948, 5.3), new Vec3(18.499, 8.066, 5.3), new Vec3(18.499, 8.066, 5.28),
            new Vec3(18.499, 8.103, 5.28), new Vec3(18.499, 8.103, 5.2), new Vec3(18.499, 8.061, 5.2),
            new Vec3(18.499, 8.061, 5.05), new Vec3(18.499, 8, 5.05), new Vec3(18.499, 8, 4.85));
        for (int i = 0; i + 1 < points.size(); i++) {
            assertEquals(Verification.PERMITTED, climb(points.get(i), points.get(i + 1), i + 2 == points.size()), "Step " + i);
        }
    }

    @Test
    void climbsInsideTheLadder() {
        assertEquals(Verification.PERMITTED, climb(new Vec3(18.5, 5, 5.3), new Vec3(18.5, 6, 5.3), false));
    }

    @Test
    void risingBeyondTheLadderTopIsStillAnIllegalClimb() {
        assertEquals(Verification.BLOCKED, climb(new Vec3(18.499, 8, 5.3), new Vec3(18.499, 8.7, 5.3), false));
    }

    @Test
    void leavingTheLadderTopAwayFromAnyFloorIsBlocked() {
        assertEquals(Verification.BLOCKED, climb(new Vec3(18.499, 8.05, 5.3), new Vec3(19.9, 8.05, 5.3), false));
    }

    @Test
    void climbingAWallWithoutALadderIsBlocked() {
        assertEquals(Verification.BLOCKED, climb(new Vec3(16.5, 4, 5.3), new Vec3(16.5, 4.5, 5.3), false));
    }

    private static Verification climb(Vec3 from, Vec3 to, boolean supported) {
        return MOVEMENT.verify(from, to, TraversalType.CLIMB, List.of(), supported, null);
    }

    private static ClientGuidedMovement movement() {
        var blocks = List.of(new AABB(8, 3, 0, 21, 4, 6), new AABB(8, 4, 6, 21, 12, 7),
            new AABB(18, 4, 5.8125, 19, 8, 6), new AABB(12, 7, 0, 21, 8, 5));
        var ladder = IntStream.rangeClosed(4, 7).mapToObj(y -> new BlockPos(18, y, 5)).toList();
        var observed = new HashMap<Long, List<AABB>>();
        for (var cell : BlockPos.betweenClosed(new BlockPos(8, 0, -2), new BlockPos(24, 12, 9))) observed.put(cell.asLong(), List.of());
        var geometry = new NavigationSeedGeometry(new NavigationObstacles(blocks), Set.copyOf(ladder), Set.of(), Set.of(),
            Set.of(ChunkPos.pack(0, -1), ChunkPos.pack(1, -1), ChunkPos.pack(0, 0), ChunkPos.pack(1, 0)), observed);
        return new ClientGuidedMovement(geometry, null, new NavigationAccessSnapshot(0, true, Set.of()));
    }
}
