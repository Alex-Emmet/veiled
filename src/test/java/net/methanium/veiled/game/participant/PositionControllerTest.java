package net.methanium.veiled.game.participant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.ContainmentMode;
import net.methanium.veiled.position.CorrectionReason;
import net.methanium.veiled.position.PlayerMovementPort;
import net.methanium.veiled.position.PreparedPositionChange;
import net.methanium.veiled.position.PositionAssignment;
import net.methanium.veiled.position.PositionAssignments;
import net.methanium.veiled.position.PositionConstraint;
import net.methanium.veiled.position.PositionController;
import net.methanium.veiled.position.PositionState;
import net.methanium.veiled.position.PositionTiming;

class PositionControllerTest {
    private static final PositionRegion SEAT = new PositionRegion(1, 0, 1, 0, 0, 1);
    private static final PositionRegion OTHER_SEAT = new PositionRegion(9, 0, 9, 0, 0, 1);

    // Records every port operation; inside() answers from the current set of satisfied constraints.
    private static final class Movement implements PlayerMovementPort {
        final Set<UUID> online = new HashSet<>();
        final Set<PositionConstraint> satisfied = new HashSet<>();
        final Map<UUID, PositionState> installed = new HashMap<>();
        final List<String> operations = new ArrayList<>();
        boolean teleportSatisfies = true;
        boolean placementFails;
        boolean preparationFails;
        boolean stalePreparation;
        public boolean online(UUID player) { return online.contains(player); }
        public boolean readyForContainment(UUID player) { return online.contains(player); }
        public boolean inside(UUID player, PositionConstraint constraint) { return online(player) && satisfied.contains(constraint); }
        public PreparedPositionChange preparePositionState(UUID player, PositionState state) {
            if (preparationFails) throw new IllegalStateException("Compilation failed");
            return new PreparedPositionChange() {
                public void requireCurrent() { if (stalePreparation) throw new IllegalStateException("Stale preparation"); }
                public void install() {
                    installed.put(player, state);
                    clearValidPosition(player);
                }
                public void close() {}
            };
        }
        public PreparedPositionChange preparePositionRelease(UUID player) {
            return preparePositionState(player, null);
        }
        public void rememberValidPosition(UUID player) { operations.add("remember"); }
        public void clearValidPosition(UUID player) { operations.add("clear"); }
        public void restoreLastValidPosition(UUID player, PositionRegion fallback, CorrectionReason reason) { operations.add("restore"); }
        public void teleport(UUID player, PositionRegion region, CorrectionReason reason) {
            operations.add("teleport");
            if (teleportSatisfies && online(player)) satisfied.add(new PositionConstraint.Region(region));
        }
        public void validatePlacement(UUID player, PositionAssignment assignment) {
            if (placementFails) throw new IllegalStateException("Invalid placement");
        }
    }

    private final UUID id = UUID.randomUUID();
    private final Movement movement = new Movement();
    private final List<UUID> publications = new ArrayList<>();
    private final PositionController positions = new PositionController(movement, publications::add);

    @Test
    void failedPreparationPreservesAssignmentBindingCheckpointAndPublication() {
        positions.assign(id, PositionAssignments.free(PositionKind.MEETING_SEAT, SEAT));
        var before = failPreparation();
        assertThrows(IllegalStateException.class,
            () -> positions.assign(id, PositionAssignments.free(PositionKind.MEETING_SEAT, OTHER_SEAT)));
        assertUnchanged(before);
        movement.preparationFails = false;
        positions.assign(id, PositionAssignments.free(PositionKind.MEETING_SEAT, OTHER_SEAT));
        assertEquals(before.revision() + 1, positions.state(id).revision());
    }

    @Test
    void failedLockReleaseAndTravelPreparationPreserveTheActiveAssignment() {
        positions.assign(id, PositionAssignments.meetingArea(SEAT));
        var before = failPreparation();
        assertThrows(IllegalStateException.class, positions::clearLocks);
        assertThrows(IllegalStateException.class,
            () -> positions.assignAndTransition(id,
                PositionAssignments.containAfterArrival(PositionKind.MEETING_SEAT, OTHER_SEAT), 1, new PositionTiming(2)));
        assertThrows(IllegalStateException.class, () -> positions.teleportToAssignment(id));
        assertUnchanged(before);
    }

    @Test
    void staleReleasePreservesAllAssignmentsAndCheckpoints() {
        var other = UUID.randomUUID();
        positions.assign(id, PositionAssignments.free(PositionKind.MEETING_SEAT, SEAT));
        positions.assign(other, PositionAssignments.free(PositionKind.MEETING_SEAT, OTHER_SEAT));
        var before = new HashMap<>(movement.installed);
        movement.operations.clear();
        publications.clear();
        movement.stalePreparation = true;
        assertThrows(IllegalStateException.class, positions::clear);
        assertEquals(before.get(id), positions.state(id));
        assertEquals(before.get(other), positions.state(other));
        assertEquals(before, movement.installed);
        assertNoPublishedChanges();
    }

    private PositionState failPreparation() {
        movement.operations.clear();
        publications.clear();
        movement.preparationFails = true;
        return positions.state(id);
    }

    private void assertUnchanged(PositionState before) {
        assertEquals(before, positions.state(id));
        assertEquals(before, movement.installed.get(id));
        assertNoPublishedChanges();
    }

    private void assertNoPublishedChanges() {
        assertTrue(movement.operations.isEmpty());
        assertTrue(publications.isEmpty());
    }

    @Test
    void seatedPlayerNeedsNoGuidanceAndComplianceChangesPublishWithoutTransition() {
        movement.online.add(id);
        movement.satisfied.add(new PositionConstraint.Region(SEAT));
        positions.assign(id, PositionAssignments.free(PositionKind.MEETING_SEAT, SEAT));
        publications.clear();
        assertTrue(positions.atAssignment(id));
        assertFalse(needsGuidance(id));
        positions.tick(1);
        assertEquals(0, publications.size());
        movement.satisfied.clear();
        positions.tick(2);
        assertTrue(needsGuidance(id));
        assertEquals(1, publications.size());
        movement.satisfied.add(new PositionConstraint.Region(SEAT));
        positions.tick(3);
        assertFalse(needsGuidance(id));
        assertEquals(2, publications.size());
    }

    private boolean needsGuidance(UUID player) {
        var target = positions.assignment(player).target();
        return net.methanium.veiled.client.hud.ClientUiState.needsPositionGuidance(
            new net.methanium.veiled.network.view.gameplay.participant.PositionView(positions.assignment(player).kind(), "test",
                target.x(), target.y(), target.z(), target.radius(), 0, positions.atAssignment(player)));
    }

    @Test
    void earlyArrivalLatchesContainmentAndClearsTheDeadlineWithoutTeleporting() {
        movement.online.add(id);
        positions.assignAndTransition(id, PositionAssignments.containAfterArrival(PositionKind.MEETING_SEAT, SEAT),
            10, new PositionTiming(20));
        assertEquals(30, positions.transition(id).deadlineTick());
        assertFalse(movement.installed.get(id).containmentActive());

        movement.satisfied.add(new PositionConstraint.Region(SEAT));
        positions.acceptedMovement(id);

        assertNull(positions.transition(id));
        assertTrue(positions.containmentActive(id));
        assertTrue(movement.installed.get(id).containmentActive());
        positions.tick(30);
        assertFalse(movement.operations.contains("teleport"));
    }

    private void assignSeatWhileInside() {
        movement.online.add(id);
        movement.satisfied.add(new PositionConstraint.Region(SEAT));
        positions.assignAndTransition(id, PositionAssignments.containAfterArrival(PositionKind.MEETING_SEAT, SEAT),
            10, new PositionTiming(20));
    }

    @Test
    void playerAlreadyInsideATravelTargetSettlesImmediately() {
        assignSeatWhileInside();
        assertNull(positions.transition(id));
        assertTrue(positions.containmentActive(id));
    }

    @Test
    void transitionPlacesAtDeadlineAndSettlesWithoutANewGracePeriod() {
        movement.online.add(id);
        positions.assignAndTransition(id, PositionAssignments.containAfterArrival(PositionKind.MEETING_SEAT, SEAT),
            10, new PositionTiming(2));
        positions.tick(11);
        assertFalse(movement.operations.contains("teleport"));
        positions.tick(12);
        assertTrue(movement.operations.contains("teleport"));
        assertNull(positions.transition(id));
        assertTrue(positions.containmentActive(id));
        movement.satisfied.clear();
        positions.tick(13);
        assertEquals("restore", movement.operations.getLast());
        assertNull(positions.transition(id));
    }

    @Test
    void seatReplacementRemovesTheOldLatchBeforePublishing() {
        assignSeatWhileInside();
        assertTrue(positions.containmentActive(id));

        positions.assignAndTransition(id, PositionAssignments.containAfterArrival(PositionKind.EXECUTION_SLOT, OTHER_SEAT),
            11, new PositionTiming(20));

        PositionState installed = movement.installed.get(id);
        assertFalse(installed.containmentActive());
        assertEquals(OTHER_SEAT, installed.assignment().target());
        assertEquals(31, installed.transition().deadlineTick());
        assertEquals("clear", movement.operations.getLast());
    }

    @Test
    void failedPlacementDoesNotClaimArrival() {
        movement.online.add(id);
        movement.placementFails = true;
        positions.assignAndTransition(id, PositionAssignments.containAfterArrival(PositionKind.MEETING_SEAT, SEAT),
            10, new PositionTiming(2));
        assertThrows(IllegalStateException.class, () -> positions.tick(12));
        assertFalse(positions.containmentActive(id));
        assertEquals(12, positions.transition(id).deadlineTick());
    }

    @Test
    void offlineAssignmentsWaitForReconnectPlacement() {
        positions.assign(id, PositionAssignments.meetingArea(SEAT));
        assertTrue(positions.containmentActive(id));
        positions.tick(5);
        assertFalse(movement.operations.contains("restore"));

        movement.online.add(id);
        movement.satisfied.add(new PositionConstraint.Region(SEAT));
        movement.satisfied.add(new PositionConstraint.Horizontal(SEAT.horizontalRegion()));
        positions.teleportToAssignment(id);
        assertEquals(List.of("clear", "teleport", "remember"), movement.operations.subList(1, 4));
    }

    @Test
    void arrivedContainmentConfinesOfflineArrivalsAndRejectsConnectedStragglers() {
        UUID offline = UUID.randomUUID();
        movement.online.add(id);
        var seat = PositionAssignments.containAfterArrival(PositionKind.MEETING_SEAT, SEAT);
        positions.assignAndTransition(id, seat, 10, new PositionTiming(20));
        positions.assignAndTransition(offline, seat, 10, new PositionTiming(20));
        assertThrows(IllegalStateException.class, positions::activateArrivedContainment);

        movement.satisfied.add(new PositionConstraint.Region(SEAT));
        positions.activateArrivedContainment();
        assertTrue(positions.containmentActive(id));
        assertTrue(positions.containmentActive(offline));
        assertNull(positions.transition(offline));
    }

    @Test
    void releaseAndClearPublishAnUnrestrictedState() {
        movement.online.add(id);
        positions.assign(id, PositionAssignments.meetingArea(SEAT));
        positions.clearLocks();
        PositionState released = movement.installed.get(id);
        assertEquals(ContainmentMode.NONE, released.assignment().containmentMode());
        assertFalse(released.containmentActive());
        assertNull(released.transition());

        publications.clear();
        positions.clear();
        assertNull(movement.installed.get(id));
        assertEquals(List.of(id), publications);
        assertNull(positions.assignment(id));
    }

    @Test
    void immediateContainmentRecoversAnOutsidePlayerWithinTheMutation() {
        movement.online.add(id);
        positions.assign(id, PositionAssignments.meetingArea(SEAT));
        assertEquals(List.of("clear", "restore"), movement.operations);
        assertThrows(IllegalArgumentException.class,
            () -> positions.assign(id, PositionAssignments.containAfterArrival(PositionKind.MEETING_SEAT, SEAT)));
        assertThrows(IllegalArgumentException.class,
            () -> positions.assignAndTransition(id, PositionAssignments.meetingArea(SEAT), 1, new PositionTiming(1)));
    }

    @Test
    void stateRevisionsIncreaseAcrossReplacementAndClearing() {
        positions.assign(id, PositionAssignments.free(PositionKind.FREE, SEAT));
        long first = positions.state(id).revision();
        positions.clear();
        positions.assign(id, PositionAssignments.free(PositionKind.FREE, SEAT));
        assertTrue(positions.state(id).revision() > first + 1);
    }

    @Test
    void connectedSessionPlayersMustAllBeInside() {
        var session = TestSessionFactory.create(1);
        var player = session.players().getFirst();
        player.setConnected(true);
        movement.online.add(player.id());
        positions.assignAndTransition(player.id(), PositionAssignments.free(PositionKind.HOUSE, SEAT), 10, new PositionTiming(2));
        assertFalse(positions.allConnectedPlayersInside(session.players()));
        positions.tick(12);
        assertTrue(positions.allConnectedPlayersInside(session.players()));
        assertFalse(positions.containmentActive(player.id()));
    }
}
