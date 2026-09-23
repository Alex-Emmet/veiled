package net.methanium.veiled.position;

import java.util.HashMap;
import java.util.List;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;
import net.minecraft.server.level.ServerPlayer;

public final class PositionController {
    private final GameSession session;
    private final Map<UUID, PositionAssignment>
        assignments = new HashMap<>();

    private final Map<UUID, PositionTransition>
        transitions = new HashMap<>();

    public PositionController(GameSession session) {
        this.session = session;
    }

    public void assign(
        UUID player,
        PositionAssignment assignment
    ) {
        assignments.put(player, assignment);
    }

    public void assignAndTransition(
        UUID player,
        PositionAssignment assignment,
        long tick,
        PositionTiming timing
    ) {
        assignments.put(player, assignment);
        transitions.put(player, new PositionTransition(
            tick + timing.graceTicks(),
            tick + timing.graceTicks() + timing.pullTicks()
        ));
        session.notifyRequiredPosition(player, assignment);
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
        ServerPlayer player = session.serverPlayer(playerId);
        if (player != null) session.teleportToRegion(player, assignment.region());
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
            ServerPlayer player = session.serverPlayer(playerId);
            if (player == null || inside(player, assignment.region())) {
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
                net.methanium.veiled.server.MinecraftPlayerAdapter.pullToward(
                    player, assignment.region(), session.config().pullStrength()
                );
                continue;
            }
            session.teleportToRegion(player, assignment.region());
            transitions.remove(playerId);
            assignments.put(playerId, new PositionAssignment(
                assignment.kind(), assignment.region(), true
            ));
        }
    }

    private void beginCorrection(UUID playerId, long tick) {
        transitions.put(playerId, new PositionTransition(
            tick,
            tick + session.config().positionPullTicks()
        ));
    }

    public boolean allConnectedPlayersInside(Collection<UUID> playerIds) {
        boolean foundConnected = false;
        for (UUID playerId : playerIds) {
            GamePlayer gamePlayer = session.findPlayer(playerId);
            if (gamePlayer == null || !gamePlayer.connected()) continue;
            foundConnected = true;
            PositionAssignment assignment = assignments.get(gamePlayer.id());
            ServerPlayer player = session.serverPlayer(gamePlayer.id());
            if (assignment == null || player == null || !inside(player, assignment.region())) return false;
        }
        return foundConnected;
    }

    public boolean allConnectedPlayersInside(List<GamePlayer> players) {
        return allConnectedPlayersInside(players.stream().map(GamePlayer::id).toList());
    }

    public boolean allConnectedPlayersInsideTargets(
        Collection<GamePlayer> players,
        java.util.function.Function<GamePlayer, PositionRegion> target
    ) {
        boolean foundConnected = false;
        for (GamePlayer gamePlayer : players) {
            if (!gamePlayer.connected()) continue;
            ServerPlayer player = session.serverPlayer(gamePlayer.id());
            if (player == null) continue;
            foundConnected = true;
            PositionRegion region = target.apply(gamePlayer);
            if (region == null || !inside(player, region)) return false;
        }
        return foundConnected;
    }

    public void forceIntoPosition(Collection<UUID> playerIds) {
        for (UUID id : playerIds) {
            PositionAssignment assignment = assignments.get(id);
            if (assignment == null) continue;
            ServerPlayer player = session.serverPlayer(id);
            if (player != null) session.teleportToRegion(player, assignment.region());
            transitions.remove(id);
            assignments.put(id, new PositionAssignment(assignment.kind(), assignment.region(), true));
        }
    }

    public void forceAllIntoPosition() {
        for (var entry : assignments.entrySet()) {
            ServerPlayer player = session.serverPlayer(entry.getKey());
            if (player != null) session.teleportToRegion(player, entry.getValue().region());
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

    private boolean inside(
        ServerPlayer player,
        PositionRegion region
    ) {
        if (player.level() != session.levelFor(region)) {
            return false;
        }

        double dx =
            player.getX() - region.x();

        double dy =
            player.getY() - region.y();

        double dz =
            player.getZ() - region.z();

        return dx * dx
            + dy * dy
            + dz * dz
            <= region.radius()
                * region.radius();
    }
}
