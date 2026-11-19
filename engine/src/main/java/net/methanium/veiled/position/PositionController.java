package net.methanium.veiled.position;

import net.methanium.veiled.game.session.random.*;

import java.util.HashMap;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.random.TickMath;

public final class PositionController {
    private final GameConfig config;
    private final PlayerMovementPort movement;
    private final Consumer<UUID> assignmentChanged;
    private final Map<UUID, PositionAssignment>
        assignments = new HashMap<>();

    private final Map<UUID, PositionTransition>
        transitions = new HashMap<>();
    private final Map<UUID, Boolean> compliance = new HashMap<>();
    private final Map<UUID, Long> outsideSince = new HashMap<>();

    public PositionController(GameConfig config, PlayerMovementPort movement, Consumer<UUID> assignmentChanged) {
        this.config = config;
        this.movement = movement;
        this.assignmentChanged = assignmentChanged;
    }

    public void assign(
        UUID player,
        PositionAssignment assignment
    ) {
        assignments.put(player, assignment);
        outsideSince.remove(player);
        compliance.put(player, atAssignment(player));
        transitions.remove(player);
        movement.clearValidPosition(player);
        if (movement.online(player) && movement.inside(player, assignment.constraint())) movement.rememberValidPosition(player);
    }

    public void assignAndTransition(
        UUID player,
        PositionAssignment assignment,
        long tick,
        PositionTiming timing
    ) {
        assignments.put(player, assignment);
        outsideSince.remove(player);
        compliance.put(player, atAssignment(player));
        movement.clearValidPosition(player);
        transitions.put(player, new PositionTransition(
            TickMath.deadline(tick, timing.arrivalTicks())
        ));
        assignmentChanged.accept(player);
    }

    public PositionAssignment assignment(
        UUID player
    ) {
        return assignments.get(player);
    }

    public PositionTransition transition(UUID player) {
        return transitions.get(player);
    }

    public boolean atAssignment(UUID playerId) {
        PositionAssignment assignment = assignments.get(playerId);
        return assignment != null && movement.online(playerId)
            && movement.inside(playerId, assignment.constraint());
    }

    public boolean inside(UUID player, PositionConstraint constraint) {
        return movement.online(player) && movement.inside(player, constraint);
    }

    public void enforceBoundary(UUID player, boolean inside, PositionRegion fallback, long tick) {
        if (inside) {
            outsideSince.remove(player);
            movement.rememberValidPosition(player);
            return;
        }
        long since = outsideSince.computeIfAbsent(player, ignored -> tick);
        if (tick - since > config.positionCorrectionGraceTicks()) {
            movement.restoreLastValidPosition(player, fallback, CorrectionReason.PLAY_AREA_RESTORE);
            outsideSince.remove(player);
        } else {
            movement.pullTowardPosition(player, fallback, CorrectionReason.PLAY_AREA_PULL);
        }
    }

    public void lockAllCurrentAssignments(PositionLockMode mode) {
        assignments.replaceAll((id, assignment) -> new PositionAssignment(
            assignment.kind(), assignment.target(), assignment.constraint(), mode));
        transitions.clear();
        outsideSince.clear();
    }

    public void teleportToAssignment(UUID playerId) {
        PositionAssignment assignment = assignments.get(playerId);
        if (assignment == null) throw new IllegalStateException("No position assignment for " + playerId);
        movement.clearValidPosition(playerId);
        movement.teleport(playerId, assignment.target(), CorrectionReason.FORCED_ASSIGNMENT);
        outsideSince.remove(playerId);
        if (movement.inside(playerId, assignment.constraint())) movement.rememberValidPosition(playerId);
    }

    public void beginTransition(
        UUID player,
        long deadlineTick
    ) {
        transitions.put(
            player,
            new PositionTransition(
                deadlineTick
            )
        );
    }

    public void tick(long currentTick) {
        for (var entry : assignments.entrySet()) {
            UUID playerId = entry.getKey();
            PositionAssignment assignment = entry.getValue();
            PositionTransition before = transitions.get(playerId);
            tickAssignment(playerId, assignment, currentTick);
            boolean inside = atAssignment(playerId);
            Boolean previous = compliance.put(playerId, inside);
            if (!java.util.Objects.equals(previous, inside)
                    || !java.util.Objects.equals(before, transitions.get(playerId))) {
                assignmentChanged.accept(playerId);
            }
        }
    }

    private void tickAssignment(UUID playerId, PositionAssignment assignment, long currentTick) {
        if (!movement.online(playerId)) return;
        if (movement.inside(playerId, assignment.constraint())) {
            outsideSince.remove(playerId);
            movement.rememberValidPosition(playerId);
            transitions.remove(playerId);
            return;
        }
        if (assignment.lockMode() == PositionLockMode.HARD) {
            transitions.remove(playerId);
            outsideSince.remove(playerId);
            movement.restoreLastValidPosition(playerId, assignment.target(), CorrectionReason.HARD_ASSIGNMENT);
            return;
        }
        PositionTransition transition = transitions.get(playerId);
        // Explicit arrival transitions still run when return-home movement is otherwise free.
        if (transition == null) {
            if (assignment.lockMode() == PositionLockMode.CORRECTIVE) beginCorrection(playerId, currentTick);
        } else if (currentTick >= transition.deadlineTick()) {
            movement.teleport(playerId, assignment.target(), CorrectionReason.ASSIGNMENT_GRACE_EXPIRED);
            transitions.remove(playerId);
            outsideSince.remove(playerId);
        }
        if (assignment.lockMode() == PositionLockMode.CORRECTIVE && outsideSince.containsKey(playerId))
            movement.pullTowardPosition(playerId, assignment.target(), CorrectionReason.ASSIGNMENT_PULL);
    }

    private void beginCorrection(UUID playerId, long tick) {
        outsideSince.put(playerId, tick);
        transitions.put(playerId, new PositionTransition(
            TickMath.deadline(tick, config.positionCorrectionGraceTicks())
        ));
    }

    public boolean allConnectedPlayersInside(Collection<GamePlayer> players) {
        boolean foundConnected = false;
        for (GamePlayer player : players) {
            if (!player.connected()) continue;
            foundConnected = true;
            PositionAssignment assignment = assignments.get(player.id());
            if (assignment == null || !movement.online(player.id()) || !movement.inside(player.id(), assignment.constraint())) return false;
        }
        return foundConnected;
    }

    public boolean allConnectedPlayersInsideTargets(
        Collection<GamePlayer> players,
        Function<GamePlayer, PositionRegion> target
    ) {
        boolean foundConnected = false;
        for (GamePlayer gamePlayer : players) {
            if (!gamePlayer.connected()) continue;
            if (!movement.online(gamePlayer.id())) continue;
            foundConnected = true;
            PositionRegion region = target.apply(gamePlayer);
            if (region == null || !movement.inside(gamePlayer.id(), new PositionConstraint.Region(region))) return false;
        }
        return foundConnected;
    }

    public void forceIntoPosition(Collection<UUID> playerIds) {
        for (UUID id : playerIds) {
            PositionAssignment assignment = assignments.get(id);
            if (assignment == null) continue;
            movement.teleport(id, assignment.target(), CorrectionReason.FORCED_ASSIGNMENT);
            transitions.remove(id);
            outsideSince.remove(id);
        }
    }

    public void forceAllIntoPosition() {
        for (var entry : assignments.entrySet()) {
            movement.teleport(entry.getKey(), entry.getValue().target(), CorrectionReason.FORCED_ASSIGNMENT);
            transitions.remove(entry.getKey());
            outsideSince.remove(entry.getKey());
        }
    }

    public void clearLocks() {
        outsideSince.clear();
        assignments.replaceAll((id, assignment) -> new PositionAssignment(
            assignment.kind(), assignment.target(), assignment.constraint(), PositionLockMode.NONE
        ));
    }

    public void clear() {
        assignments.keySet().forEach(movement::clearValidPosition);
        assignments.clear();
        transitions.clear();
        compliance.clear();
        outsideSince.clear();
    }

}
