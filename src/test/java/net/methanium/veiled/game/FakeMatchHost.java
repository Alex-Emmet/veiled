package net.methanium.veiled.game;

import java.util.UUID;

import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.position.PlayerMovementPort;

final class FakeMatchHost implements MatchHost {
    private final java.util.Set<UUID> revealed = new java.util.HashSet<>();
    private final PlayerMovementPort movement = new PlayerMovementPort() {
        public boolean online(UUID player) { return false; }
        public boolean inside(UUID player, PositionRegion region) { return false; }
        public void pullToward(UUID player, PositionRegion region, double strength) {}
        public void teleport(UUID player, PositionRegion region) {}
    };

    public PlayerMovementPort movement() { return movement; }
    public long currentTick() { return 0; }
    public String playerName(UUID playerId) { return playerId.toString(); }
    public void beginEvening() {}
    public void pauseWorldTime() {}
    public void resumeWorldTime() {}
    public void freezeAtMidnight() {}
    public void beginMorning() {}
    public void initializeParticipant(UUID playerId, PositionRegion house) {}
    public void prepareReconnectedParticipant(UUID playerId) {}
    public void enforceRestrictedInventory(UUID playerId) {}
    public void releaseParticipant(UUID playerId) {}
    public String runtimeWorldId() { return "test:runtime"; }
    public MatchPresentation presentation(GameSession session) {
        return new MatchPresentation() {
            public void beginMatch() {}
            public void restoreParticipant(UUID playerId) {}
            public void revealLifeState(UUID playerId) { revealed.add(playerId); }
            public void revealAllLifeStates() { session.players().forEach(player -> revealed.add(player.id())); }
            public boolean publiclyAlive(UUID playerId) {
                var player = session.findPlayer(playerId);
                return player != null && (player.alive() || !revealed.contains(playerId));
            }
            public void endMatch() {}
            public void setNomineeGlow(UUID playerId, boolean glowing) {}
            public void splash(UUID playerId, String title, String subtitle) {}
            public void splashAll(String title, String subtitle) {}
            public void splashAll(String title, String subtitle, String argument) {}
        };
    }
    public MatchViews views(GameSession session) {
        return new MatchViews() {
            public void publish(UUID playerId) {}
            public void publishAll() {}
            public void sessionEnded(UUID playerId) {}
        };
    }
}
