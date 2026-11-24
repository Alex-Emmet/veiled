package net.methanium.veiled.client.voice.geometry;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static net.methanium.veiled.client.voice.geometry.AcousticVisibility.Visibility.*;

class VoicePathSolverTest {
    private static final int SIZE = 12;
    private final List<List<AABB>> cells = new ArrayList<>();
    private final List<VoiceGeometrySnapshot.Opening> openings = new ArrayList<>();

    VoicePathSolverTest() {
        for (int y = 0; y < SIZE; y++) for (int z = 0; z < SIZE; z++) for (int x = 0; x < SIZE; x++)
            cells.add(x == 0 || y == 0 || z == 0 || x == SIZE - 1 || y == SIZE - 1 || z == SIZE - 1
                ? List.of(new AABB(x, y, z, x + 1, y + 1, z + 1)) : List.of());
    }

    private void cell(int x, int y, int z, List<AABB> boxes) { cells.set((y * SIZE + z) * SIZE + x, boxes); }
    private void wall() {
        for (int y = 1; y < SIZE - 1; y++) for (int z = 1; z < SIZE - 1; z++)
            cell(5, y, z, List.of(new AABB(5, y, z, 6, y + 1, z + 1)));
    }
    private VoiceGeometrySnapshot scene(long revision) {
        return new VoiceGeometrySnapshot(revision, BlockPos.ZERO, SIZE, SIZE, SIZE, cells, openings);
    }
    private VoicePathSolver.Result solve(VoiceGeometrySnapshot scene, Vec3 a, Vec3 b) {
        return new VoicePathSolver().solve(scene, a, b, 16000, null, 1.5);
    }

    @Test void observerTransmissionRetainsDoorAssemblyAcrossSegments() {
        var box = new AABB(5.45, 2, 3, 5.55, 3, 4);
        var upper = new AABB(5.45, 3, 3, 5.55, 4, 4);
        cell(5, 2, 3, List.of(box));
        cell(5, 3, 3, List.of(upper));
        var lowerPos = new BlockPos(5, 2, 3);
        var panel = new VoiceGeometrySnapshot.Panel(lowerPos, VoiceGeometrySnapshot.PanelKind.DOOR, List.of(box));
        var upperPanel = new VoiceGeometrySnapshot.Panel(lowerPos, VoiceGeometrySnapshot.PanelKind.DOOR, List.of(upper));
        var scene = new VoiceGeometrySnapshot(1, BlockPos.ZERO, SIZE, SIZE, SIZE, cells, openings,
            java.util.Map.of(lowerPos, panel, lowerPos.above(), upperPanel));
        var from = new Vec3(2.5, 2.5, 3.5);
        var to = new Vec3(8.5, 2.5, 3.5);
        assertEquals(BLOCKED, AcousticVisibility.test(scene, from, to));
        var profile = net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.OBSERVER;
        var segment = AcousticVisibility.segment(scene, from, to, profile);
        assertEquals(CLEAR, segment.visibility());
        assertEquals(java.util.Set.of(lowerPos), segment.panels());
        var upperSegment = AcousticVisibility.segment(scene, new Vec3(2.5, 3.5, 3.5), new Vec3(8.5, 3.5, 3.5), profile);
        assertEquals(CLEAR, upperSegment.visibility());
        assertEquals(java.util.Set.of(lowerPos), upperSegment.panels());
        var result = new VoicePathSolver().solve(scene, from, to, 16000, null, 1.5, profile);
        assertEquals(VoicePathSolver.Status.FOUND, result.status());
        assertEquals(java.util.Set.of(lowerPos), result.path().crossedPanels());
        cell(6, 2, 3, null);
        var unknown = new VoiceGeometrySnapshot(2, BlockPos.ZERO, SIZE, SIZE, SIZE, cells, openings, java.util.Map.of(lowerPos, panel));
        assertEquals(UNKNOWN, AcousticVisibility.segment(unknown, from, to, profile).visibility());
    }

    @Test void emptyRoomIsDirectAndSnapshotIsDetached() {
        var scene = scene(1);
        Vec3 a = new Vec3(2.5, 2.5, 2.5), b = new Vec3(8.5, 2.5, 2.5);
        wall();
        var result = solve(scene, a, b);
        assertTrue(result.path().direct());
        assertEquals(a, result.path().apparentSource());
        assertEquals(6, result.path().pathLength());
    }

    @Test void openDoorLocalizesAtClearOpeningAndIncludesBothSegments() {
        wall();
        for (int y = 2; y <= 3; y++) {
            cell(5, y, 7, List.of(new AABB(5, y, 7, 6, y + 1, 7.1875)));
            openings.add(new VoiceGeometrySnapshot.Opening(new BlockPos(5, y, 7), true));
        }
        Vec3 a = new Vec3(2.5, 2.5, 3.5), b = new Vec3(8.5, 2.5, 3.5);
        var scene = scene(1);
        var result = solve(scene, a, b);
        assertEquals(VoicePathSolver.Status.FOUND, result.status());
        var path = result.path();
        assertFalse(path.direct());
        assertEquals(6.03, path.apparentSource().x, 0.01);
        assertTrue(path.apparentSource().z > 7.1875 && path.apparentSource().z < 8);
        assertTrue(path.pathLength() > a.distanceTo(b));
        assertTrue(path.pathLength() > path.apparentSource().distanceTo(b));
        assertTrue(path.firstWaypoint().z > a.z);
        for (int i = 1; i < path.points().size(); i++)
            assertEquals(CLEAR, AcousticVisibility.test(scene, path.points().get(i - 1), path.points().get(i)));
    }

    @Test void closedDoorNeverCreatesFreeSpaceRoute() {
        wall();
        var result = solve(scene(2), new Vec3(2.5, 2.5, 3.5), new Vec3(8.5, 2.5, 3.5));
        assertEquals(VoicePathSolver.Status.BLOCKED, result.status());
        assertNull(result.path());
    }

    @Test void unknownGeometryIsNotReportedAsSolidOrTraversed() {
        cell(5, 2, 3, null);
        var scene = scene(1);
        Vec3 a = new Vec3(2.5, 2.5, 3.5), b = new Vec3(8.5, 2.5, 3.5);
        assertEquals(UNKNOWN, AcousticVisibility.test(scene, a, b));
        assertEquals(VoicePathSolver.Status.INCOMPLETE, solve(scene, a, b).status());
    }

    @Test void thinPlateBlocksRayButPartialCellAllowsRealOpening() {
        cell(5, 2, 3, List.of(new AABB(5.01, 2, 3, 5.02, 2.6, 4)));
        var scene = scene(1);
        assertEquals(BLOCKED, AcousticVisibility.test(scene, new Vec3(2.5, 2.5, 3.5), new Vec3(8.5, 2.5, 3.5)));
        assertEquals(CLEAR, AcousticVisibility.test(scene, new Vec3(2.5, 2.8, 3.5), new Vec3(8.5, 2.8, 3.5)));
        assertEquals(VoicePathSolver.Status.FOUND,
            solve(scene, new Vec3(2.5, 2.5, 3.5), new Vec3(8.5, 2.5, 3.5)).status());
    }

    @Test void protrudingFenceShapeIsCheckedOutsideOwningCell() {
        cell(5, 1, 3, List.of(new AABB(5.4, 1, 3.4, 5.6, 2.5, 3.6)));
        assertEquals(BLOCKED, AcousticVisibility.test(scene(1), new Vec3(2.5, 2.2, 3.5), new Vec3(8.5, 2.2, 3.5)));
    }

    @Test void verticalPassageAndCornerHaveVerifiedArrivalSegments() {
        for (int x = 1; x < SIZE - 1; x++) for (int z = 1; z < SIZE - 1; z++)
            cell(x, 5, z, List.of(new AABB(x, 5, z, x + 1, 6, z + 1)));
        cell(7, 5, 7, List.of());
        var scene = scene(1);
        var result = solve(scene, new Vec3(2.5, 3.5, 3.5), new Vec3(3.5, 8.5, 3.5));
        assertEquals(VoicePathSolver.Status.FOUND, result.status());
        assertFalse(result.path().direct());
        assertEquals(CLEAR, AcousticVisibility.test(scene, result.path().apparentSource(), result.path().points().getLast()));
    }

    @Test void doorClosureRejectsPreviouslySelectedRoute() {
        wall();
        cell(5, 2, 7, List.of());
        Vec3 a = new Vec3(2.5, 2.5, 3.5), b = new Vec3(8.5, 2.5, 3.5);
        var path = solve(scene(1), a, b).path();
        wall();
        assertNull(VoicePathSolver.revalidate(scene(2), path, a, b));
        assertEquals(VoicePathSolver.Status.BLOCKED, new VoicePathSolver().solve(scene(2), a, b, 16000, path, 1.5).status());
    }

    @Test void lastOfMultipleDoorwaysIsTheApparentSource() {
        for (int x : new int[]{4, 7}) {
            for (int y = 1; y < SIZE - 1; y++) for (int z = 1; z < SIZE - 1; z++)
                cell(x, y, z, List.of(new AABB(x, y, z, x + 1, y + 1, z + 1)));
            for (int y = 2; y <= 3; y++) {
                cell(x, y, 7, List.of(new AABB(x, y, 7, x + 1, y + 1, 7.1875)));
                openings.add(new VoiceGeometrySnapshot.Opening(new BlockPos(x, y, 7), true));
            }
        }
        var scene = scene(1);
        Vec3 source = new Vec3(2.5, 2.5, 3.5), listener = new Vec3(9.5, 2.5, 3.5);
        var result = solve(scene, source, listener);
        assertEquals(VoicePathSolver.Status.FOUND, result.status());
        assertEquals(8.03, result.path().apparentSource().x, 0.01);
        assertEquals(CLEAR, AcousticVisibility.test(scene, result.path().apparentSource(), listener));
        assertTrue(result.path().points().stream().anyMatch(point -> Math.abs(point.x - 4.5) < 1.0e-5));
    }

    @Test void routeKeyUsesDoorwayIdentityInsteadOfApparentPosition() {
        wall();
        cell(5, 2, 7, List.of(new AABB(5, 2, 7, 6, 3, 7.1875)));
        openings.add(new VoiceGeometrySnapshot.Opening(new BlockPos(5, 2, 7), true));
        var first = solve(scene(1), new Vec3(2.5, 2.5, 3.5), new Vec3(8.5, 2.5, 3.5)).path();
        var moved = solve(scene(1), new Vec3(2.7, 2.5, 3.5), new Vec3(8.5, 2.5, 3.5)).path();
        assertEquals(first.routeKey(), moved.routeKey());

        wall();
        cell(5, 2, 7, List.of(new AABB(5, 2, 7, 6, 3, 8)));
        cell(5, 2, 4, List.of(new AABB(5, 2, 4, 6, 3, 4.1875)));
        openings.clear();
        openings.add(new VoiceGeometrySnapshot.Opening(new BlockPos(5, 2, 4), true));
        var otherDoor = solve(scene(2), new Vec3(2.5, 2.5, 3.5), new Vec3(8.5, 2.5, 3.5)).path();
        assertNotEquals(first.routeKey(), otherDoor.routeKey());
    }

    @Test void incompleteSearchReportsWhenItRunsIntoTheCaptureBoundary() {
        int side = 5;
        var geometry = new ArrayList<List<AABB>>();
        for (int y = 0; y < side; y++) for (int z = 0; z < side; z++) for (int x = 0; x < side; x++)
            geometry.add(x == 2 ? List.of(new AABB(2, y, z, 3, y + 1, z + 1)) : List.of());
        var snapshot = new VoiceGeometrySnapshot(1, BlockPos.ZERO, side, side, side, geometry, List.of());
        var source = new Vec3(1.5, 2.5, 2.5);
        var listener = new Vec3(3.5, 2.5, 2.5);
        var result = solve(snapshot, source, listener);
        assertEquals(VoicePathSolver.Status.INCOMPLETE, result.status());
        assertTrue(result.boundaryReached());

        var cursor = new VoicePathSolver.Cursor(snapshot, source, listener, null, 1.5,
            net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT);
        var step = cursor.advance(1, 4096);
        assertEquals(VoicePathSolver.Progress.YIELDED, step.progress());
        for (int slice = 0; slice < 125 && step.progress() == VoicePathSolver.Progress.YIELDED; slice++) {
            step = cursor.advance(1, 4096);
        }
        assertEquals(VoicePathSolver.Progress.WAITING_FOR_GEOMETRY, step.progress());
        assertEquals(result.expandedNodes(), step.result().expandedNodes());
    }

    @Test void trapdoorOrientationChangesVerticalPropagation() {
        for (int x = 1; x < SIZE - 1; x++) for (int z = 1; z < SIZE - 1; z++)
            cell(x, 5, z, List.of(new AABB(x, 5, z, x + 1, 6, z + 1)));
        Vec3 source = new Vec3(7.5, 3.5, 7.5), listener = new Vec3(7.5, 8.5, 7.5);
        cell(7, 5, 7, List.of(new AABB(7, 5, 7, 8, 5.1875, 8)));
        assertEquals(VoicePathSolver.Status.BLOCKED, solve(scene(1), source, listener).status());
        cell(7, 5, 7, List.of(new AABB(7, 5, 7, 8, 6, 7.1875)));
        var opened = solve(scene(2), source, listener);
        assertEquals(VoicePathSolver.Status.FOUND, opened.status());
        assertTrue(opened.path().direct());
        assertEquals(5, opened.path().pathLength());
    }

    @Test void competingOpeningsRetainCurrentRouteWithinHysteresis() {
        wall();
        cell(5, 2, 3, List.of());
        cell(5, 2, 7, List.of());
        Vec3 a = new Vec3(2.5, 2.5, 5.6), b = new Vec3(8.5, 2.5, 5.6);
        var scene = scene(1);
        var previous = solve(scene, a, b).path();
        Vec3 movedA = a.add(0, 0, -0.2), movedB = b.add(0, 0, -0.2);
        var retained = new VoicePathSolver().solve(scene, movedA, movedB, 16000, previous, 1.5).path();
        assertEquals(previous.routeId(), retained.routeId());
    }

    @Test void movementAndWorldGenerationInvalidateCacheButRotationIsNotAKey() {
        Vec3 a = new Vec3(2.5, 2.5, 3.5), b = new Vec3(8.5, 2.5, 3.5);
        var scene = scene(1);
        var entry = new VoicePathCache.Entry(1, 1, a, b, scene, solve(scene, a, b), 1, 1);
        assertTrue(entry.matches(1, a, b, 0.5));
        assertFalse(entry.matches(2, a, b, 0.5));
        assertFalse(entry.matches(1, a.add(1, 0, 0), b, 0.5));
    }
}
