package net.methanium.veiled.position;

import java.util.HashMap;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.TickMath;

public final class PositionController {
    private final GameConfig config;
    private final PlayerMovementPort movement;
    private final Consumer<UUID> assignmentChanged;
    private final Map<UUID, PositionAssignment>
        assignments = new HashMap<>();

    private final Map<UUID, PositionTransition>
        transitions = new HashMap<>();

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
        movement.clearValidPosition(player);
        transitions.put(player, new PositionTransition(
            TickMath.deadline(tick, timing.graceTicks()),
            TickMath.deadline(TickMath.deadline(tick, timing.graceTicks()), timing.pullTicks())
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

    public void lockAllCurrentAssignments(PositionLockMode mode) {
        assignments.replaceAll((id, assignment) -> new PositionAssignment(
            assignment.kind(), assignment.target(), assignment.constraint(), mode));
        transitions.clear();
    }

    public void teleportToAssignment(UUID playerId) {
        PositionAssignment assignment = assignments.get(playerId);
        if (assignment == null) throw new IllegalStateException("No position assignment for " + playerId);
        movement.clearValidPosition(playerId);
        movement.teleport(playerId, assignment.target());
        if (movement.inside(playerId, assignment.constraint())) movement.rememberValidPosition(playerId);
    }

    public void beginTransition(
        UUID player,
        long graceEndTick,
        long pullEndTick
    ) {
        transitions.put(
            player,
            new PositionTransition(
                graceEndTick,
                pullEndTick
            )
        );
    }

    public void tick(long currentTick) {
        for (var entry : assignments.entrySet()) {
            UUID playerId = entry.getKey();
            PositionAssignment assignment = entry.getValue();
            if (!movement.online(playerId)) continue;
            if (movement.inside(playerId, assignment.constraint())) {
                movement.rememberValidPosition(playerId);
                transitions.remove(playerId);
                continue;
            }

            if (assignment.lockMode() == PositionLockMode.HARD) {
                transitions.remove(playerId);
                movement.restoreLastValidPosition(playerId, assignment.target());
                continue;
            }

            PositionTransition transition = transitions.get(playerId);
            // Explicit arrival transitions still run when return-home movement is otherwise free.
            if (transition == null) {
                if (assignment.lockMode() == PositionLockMode.CORRECTIVE) beginCorrection(playerId, currentTick);
                continue;
            }
            if (currentTick < transition.graceEndTick()) continue;
            if (currentTick < transition.pullEndTick()) {
                movement.pullToward(playerId, assignment.target(), config.pullStrength());
                continue;
            }
            movement.teleport(playerId, assignment.target());
            transitions.remove(playerId);
        }
    }

    private void beginCorrection(UUID playerId, long tick) {
        long graceEnd = TickMath.deadline(tick, config.positionCorrectionGraceTicks());
        transitions.put(playerId, new PositionTransition(
            graceEnd,
            TickMath.deadline(graceEnd, config.positionPullTicks())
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
            movement.teleport(id, assignment.target());
            transitions.remove(id);
        }
    }

    public void forceAllIntoPosition() {
        for (var entry : assignments.entrySet()) {
            movement.teleport(entry.getKey(), entry.getValue().target());
            transitions.remove(entry.getKey());
        }
    }

    public void clearLocks() {
        assignments.replaceAll((id, assignment) -> new PositionAssignment(
            assignment.kind(), assignment.target(), assignment.constraint(), PositionLockMode.NONE
        ));
    }

    public void clear() {
        assignments.keySet().forEach(movement::clearValidPosition);
        assignments.clear();
        transitions.clear();
    }

}
