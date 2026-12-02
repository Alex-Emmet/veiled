package net.methanium.veiled.server.match;

import net.methanium.veiled.game.session.state.*;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

public final class PausedParticipantGuard {
    private record Anchor(ServerLevel level, Vec3 position, float yaw, float pitch) {}
    private final MinecraftServer server;
    private final Map<UUID, Anchor> anchors = new HashMap<>();
    private GameSession session;
    private boolean entered;
    public PausedParticipantGuard(MinecraftServer server) { this.server = server; }
    public void prepareAnchors(GameSession active) {
        var prepared = new HashMap<UUID, Anchor>();
        for (var participant : active.players()) {
            var player = server.getPlayerList().getPlayer(participant.id());
            if (player != null && participant.connected()) prepared.put(participant.id(),
                new Anchor(player.level(), player.position(), player.getYRot(), player.getXRot()));
        }
        anchors.clear();
        anchors.putAll(prepared);
        session = active;
        entered = false;
    }
    public void enterPreparedPause() {
        if (session == null || !session.paused()) throw new IllegalStateException("No prepared paused match");
        entered = true;
    }
    public void enforce(GameSession active) {
        if (session != active || !active.paused()) { clear(); return; }
        if (!entered) return;
        for (var participant : active.players()) {
            var player = server.getPlayerList().getPlayer(participant.id());
            if (player == null || !participant.connected()) { anchors.remove(participant.id()); continue; }
            if (!anchors.containsKey(participant.id())) reanchor(participant.id());
            var anchor = anchors.get(participant.id());
            player.setDeltaMovement(Vec3.ZERO);
            if (player.level() != anchor.level() || player.position().distanceToSqr(anchor.position()) > 0.000001)
                player.teleportTo(anchor.level(), anchor.position().x, anchor.position().y, anchor.position().z,
                    java.util.Set.of(), anchor.yaw(), anchor.pitch(), true);
        }
    }
    public void reanchor(UUID id) {
        if (session == null || !session.paused() || session.findPlayer(id) == null) return;
        var player = server.getPlayerList().getPlayer(id);
        if (player != null) anchors.put(id, new Anchor(player.level(), player.position(), player.getYRot(), player.getXRot()));
    }
    public void clear() { anchors.clear(); session = null; entered = false; }
}
