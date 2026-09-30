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
    }

    public void assignAndTransition(
        UUID player,
        PositionAssignment assignment,
        long tick,
        PositionTiming timing
    ) {
        assignments.put(player, assignment);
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

    public void lockAllCurrentAssignments() {
        assignments.replaceAll((id, assignment) -> new PositionAssignment(
            assignment.kind(), assignment.region(), true));
        transitions.clear();
    }

    public void teleportToAssignment(UUID playerId) {
        PositionAssignment assignment = assignments.get(playerId);
        if (assignment == null) throw new IllegalStateException("No position assignment for " + playerId);
        movement.teleport(playerId, assignment.region());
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
            if (!movement.online(playerId) || movement.inside(playerId, assignment.region())) {
                transitions.remove(playerId);
                continue;
            }

            PositionTransition transition = transitions.get(playerId);
            if (transition == null) {
                if (assignment.locked()) beginCorrection(playerId, currentTick);
                continue;
            }
            if (currentTick < transition.graceEndTick()) continue;
            if (currentTick < transition.pullEndTick()) {
                movement.pullToward(playerId, assignment.region(), config.pullStrength());
                continue;
            }
            movement.teleport(playerId, assignment.region());
            transitions.remove(playerId);
            assignments.put(playerId, new PositionAssignment(
                assignment.kind(), assignment.region(), true
            ));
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
            if (assignment == null || !movement.online(player.id()) || !movement.inside(player.id(), assignment.region())) return false;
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
            if (region == null || !movement.inside(gamePlayer.id(), region)) return false;
        }
        return foundConnected;
    }

    public void forceIntoPosition(Collection<UUID> playerIds) {
        for (UUID id : playerIds) {
            PositionAssignment assignment = assignments.get(id);
            if (assignment == null) continue;
            movement.teleport(id, assignment.region());
            transitions.remove(id);
            assignments.put(id, new PositionAssignment(assignment.kind(), assignment.region(), true));
        }
    }

    public void forceAllIntoPosition() {
        for (var entry : assignments.entrySet()) {
            movement.teleport(entry.getKey(), entry.getValue().region());
            transitions.remove(entry.getKey());
            assignments.put(entry.getKey(), new PositionAssignment(
                entry.getValue().kind(), entry.getValue().region(), true
            ));
        }
    }

    public void clearLocks() {
        assignments.replaceAll((id, assignment) -> new PositionAssignment(
            assignment.kind(), assignment.region(), false
        ));
    }

    public void clear() {
        assignments.clear();
        transitions.clear();
    }

}
