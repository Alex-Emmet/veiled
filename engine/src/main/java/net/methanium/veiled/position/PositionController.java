package net.methanium.veiled.position;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.random.TickMath;

public final class PositionController {
    private final PlayerMovementPort movement;
    private final Consumer<UUID> assignmentChanged;
    private final Map<UUID, PositionState> states = new HashMap<>();
    private final Map<UUID, Boolean> compliance = new HashMap<>();
    private long revision;

    public PositionController(PlayerMovementPort movement, Consumer<UUID> assignmentChanged) {
        this.movement = movement;
        this.assignmentChanged = assignmentChanged;
    }

    public void assign(UUID id, PositionAssignment assignment) {
        if (assignment.containmentMode() == ContainmentMode.AFTER_ARRIVAL)
            throw new IllegalArgumentException("Use an explicit arrival transition");
        PositionState state = commit(id, assignment, null, assignment.containmentMode() == ContainmentMode.IMMEDIATE);
        compliance.put(id, atAssignment(id));
        if (!movement.readyForContainment(id)) return;
        if (movement.inside(id, assignment.constraint())) settle(id, state);
        else if (state.containmentActive()) recoverCurrentContainment(id, state);
    }

    public void assignAndTransition(UUID id, PositionAssignment assignment, long tick, PositionTiming timing) {
        if (assignment.containmentMode() == ContainmentMode.IMMEDIATE)
            throw new IllegalArgumentException("Immediate containment cannot require travel");
        boolean arrived = movement.readyForContainment(id) && movement.insideForPreparation(id, assignment.constraint());
        PositionTransition transition = arrived ? null : new PositionTransition(TickMath.deadline(tick, timing.arrivalTicks()));
        PositionState state = commit(id, assignment, transition,
            arrived && assignment.containmentMode() == ContainmentMode.AFTER_ARRIVAL);
        compliance.put(id, arrived);
        if (arrived) settle(id, state);
    }

    public PositionAssignment assignment(UUID id) {
        PositionState state = states.get(id);
        return state == null ? null : state.assignment();
    }

    public PositionState state(UUID id) { return states.get(id); }

    public PositionTransition transition(UUID id) {
        PositionState state = states.get(id);
        return state == null ? null : state.transition();
    }

    public boolean containmentActive(UUID id) {
        PositionState state = states.get(id);
        return state != null && state.containmentActive();
    }

    public boolean atAssignment(UUID id) {
        PositionState state = states.get(id);
        return state != null && movement.online(id) && movement.inside(id, state.assignment().constraint());
    }

    public boolean inside(UUID id, PositionConstraint constraint) {
        return movement.online(id) && movement.inside(id, constraint);
    }

    // Map recovery for poses that collision could not prevent, such as leaving the vertical band.
    public void enforceBoundary(UUID id, boolean inside, PositionRegion fallback) {
        if (inside) movement.rememberValidPosition(id);
        else movement.restoreLastValidPosition(id, fallback, CorrectionReason.PLAY_AREA_RESTORE);
    }

    // Settles pending arrivals once every connected player is inside; offline players are confined for reconnect.
    public void activateArrivedContainment() {
        for (UUID id : List.copyOf(states.keySet())) {
            PositionState state = states.get(id);
            if (state.containmentActive() || state.assignment().containmentMode() != ContainmentMode.AFTER_ARRIVAL) continue;
            if (!movement.readyForContainment(id)) {
                commit(id, state.assignment(), null, true);
            } else if (movement.inside(id, state.assignment().constraint())) {
                settle(id, state);
            } else {
                throw new IllegalStateException("Connected player " + id + " has not arrived at " + state.assignment().kind());
            }
        }
    }

    public void teleportToAssignment(UUID id) {
        if (!states.containsKey(id)) throw new IllegalStateException("No position assignment for " + id);
        placeAtAssignment(id, CorrectionReason.FORCED_ASSIGNMENT);
    }

    // Arrival latches on the accepted pose, not on a client claim.
    public void acceptedMovement(UUID id) {
        PositionState state = states.get(id);
        if (state == null || state.containmentActive()
                || state.assignment().containmentMode() != ContainmentMode.AFTER_ARRIVAL) return;
        if (!movement.readyForContainment(id)) return;
        if (movement.inside(id, state.assignment().constraint())) settle(id, state);
    }

    public void tick(long currentTick) {
        for (UUID id : List.copyOf(states.keySet())) {
            PositionState before = states.get(id);
            tickAssignment(id, before, currentTick);
            boolean inside = atAssignment(id);
            Boolean previous = compliance.put(id, inside);
            if (!Objects.equals(previous, inside) && states.get(id) == before) assignmentChanged.accept(id);
        }
    }

    private void tickAssignment(UUID id, PositionState state, long tick) {
        if (!movement.readyForContainment(id)) return;
        if (movement.inside(id, state.assignment().constraint())) {
            settle(id, state);
            return;
        }
        if (state.containmentActive()) {
            recoverCurrentContainment(id, state);
            return;
        }
        PositionTransition transition = state.transition();
        if (transition != null && tick >= transition.deadlineTick()) placeAtAssignment(id, CorrectionReason.ASSIGNMENT_GRACE_EXPIRED);
    }

    public boolean allConnectedPlayersInside(Collection<GamePlayer> players) {
        boolean foundConnected = false;
        for (GamePlayer player : players) {
            if (!player.connected()) continue;
            foundConnected = true;
            if (!atAssignment(player.id())) return false;
        }
        return foundConnected;
    }

    public boolean allConnectedPlayersInside(Collection<GamePlayer> players, PositionConstraint constraint) {
        boolean foundConnected = false;
        for (GamePlayer gamePlayer : players) {
            if (!gamePlayer.connected()) continue;
            if (!movement.online(gamePlayer.id())) continue;
            foundConnected = true;
            if (!movement.inside(gamePlayer.id(), constraint)) return false;
        }
        return foundConnected;
    }

    public void forceIntoPosition(Collection<UUID> ids) {
        for (UUID id : ids) if (states.containsKey(id)) placeAtAssignment(id, CorrectionReason.FORCED_ASSIGNMENT);
    }

    public void forceAllIntoPosition() {
        forceIntoPosition(List.copyOf(states.keySet()));
    }

    public void clearLocks() {
        for (UUID id : List.copyOf(states.keySet())) {
            PositionState state = states.get(id);
            PositionAssignment assignment = state.assignment();
            if (assignment.containmentMode() == ContainmentMode.NONE && !state.containmentActive() && state.transition() == null)
                continue;
            commit(id, new PositionAssignment(assignment.kind(), assignment.target(), assignment.constraint(),
                ContainmentMode.NONE), null, false);
        }
    }

    public void clear() {
        var before = new HashMap<>(states);
        long beforeRevision = revision;
        long nextRevision = Math.incrementExact(revision);
        var prepared = new java.util.ArrayList<PreparedPositionChange>();
        try {
            for (UUID id : before.keySet()) prepared.add(movement.preparePositionRelease(id));
            prepared.forEach(PreparedPositionChange::requireCurrent);
            if (revision != beforeRevision || !states.equals(before))
                throw new IllegalStateException("Positions changed during release preparation");
            prepared.forEach(PreparedPositionChange::install);
            states.clear();
            compliance.clear();
            revision = nextRevision;
        } finally {
            prepared.forEach(PreparedPositionChange::close);
        }
        before.keySet().forEach(assignmentChanged);
    }

    private PositionState commit(UUID id, PositionAssignment assignment, PositionTransition transition, boolean active) {
        long beforeRevision = revision;
        var beforeState = states.get(id);
        var state = new PositionState(Math.incrementExact(beforeRevision), assignment, transition, active);
        try (var prepared = movement.preparePositionState(id, state)) {
            prepared.requireCurrent();
            if (revision != beforeRevision || states.get(id) != beforeState)
                throw new IllegalStateException("Position changed during preparation");
            prepared.install();
            states.put(id, state);
            revision = state.revision();
        }
        assignmentChanged.accept(id);
        return state;
    }

    private void settle(UUID id, PositionState state) {
        boolean active = state.assignment().containmentMode() != ContainmentMode.NONE;
        if (state.transition() != null || state.containmentActive() != active) commit(id, state.assignment(), null, active);
        movement.rememberValidPosition(id);
    }

    private void recoverCurrentContainment(UUID id, PositionState state) {
        movement.restoreLastValidPosition(id, state.assignment().target(), CorrectionReason.HARD_ASSIGNMENT);
        if (movement.inside(id, state.assignment().constraint())) settle(id, state);
    }

    // Recovery and forced placement settle without creating a new travel grace period.
    private void placeAtAssignment(UUID id, CorrectionReason reason) {
        PositionState state = states.get(id);
        var placed = new PositionState(Math.incrementExact(revision), state.assignment(), null,
            state.assignment().containmentMode() != ContainmentMode.NONE);
        try (var prepared = movement.preparePositionState(id, placed)) {
            prepared.requireCurrent();
        }
        movement.clearValidPosition(id);
        movement.teleport(id, state.assignment().target(), reason);
        if (movement.online(id)) movement.validatePlacement(id, state.assignment());
        settle(id, state);
    }
}
