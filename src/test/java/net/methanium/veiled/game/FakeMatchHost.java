package net.methanium.veiled.game;

import java.util.UUID;

import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.position.PlayerMovementPort;

final class FakeMatchHost implements MatchHost {
    private final net.methanium.veiled.game.photography.PhotographRepository photographs =
        new net.methanium.veiled.game.photography.PhotographRepository() {
            private final java.util.Map<UUID, byte[]> images = new java.util.HashMap<>();
            public StoredPhoto persist(UUID id, byte[] bytes, net.methanium.veiled.game.photography.FilmState.Type type) {
                images.putIfAbsent(id, bytes.clone());
                byte[] stored = images.get(id);
                return new StoredPhoto(Integer.toHexString(java.util.Arrays.hashCode(stored)), stored.length);
            }
            public byte[] read(UUID id) { return images.get(id).clone(); }
            public void deleteAll() { images.clear(); }
        };
    record PublicSplash(String title, String subtitle) {}
    final java.util.List<PublicSplash> publicSplashes = new java.util.ArrayList<>();
    final java.util.List<UUID> publications = new java.util.ArrayList<>();
    int allPublications;
    private final java.util.Set<UUID> revealed = new java.util.HashSet<>();
    UUID defendingSpeaker;
    double defendingGain = 1.0D;
    private final PlayerMovementPort movement = new PlayerMovementPort() {
        public boolean online(UUID player) { return false; }
        public boolean inside(UUID player, net.methanium.veiled.position.PositionConstraint constraint) { return false; }
        public void rememberValidPosition(UUID player) {}
        public void clearValidPosition(UUID player) {}
        public void restoreLastValidPosition(UUID player, PositionRegion fallback, net.methanium.veiled.position.CorrectionReason reason) {}
        public void pullTowardPosition(UUID player, PositionRegion fallback, net.methanium.veiled.position.CorrectionReason reason) {}
        public void teleport(UUID player, PositionRegion region, net.methanium.veiled.position.CorrectionReason reason) {}
    };

    public PlayerMovementPort movement() { return movement; }
    public net.methanium.veiled.position.RuntimePositionPlan runtimePositions() {
        var rooms = new java.util.HashMap<Integer, net.methanium.veiled.acoustic.AcousticRoomId>();
        for (int i = 0; i < 20; i++) rooms.put(i, new net.methanium.veiled.acoustic.AcousticRoomId(i));
        return new net.methanium.veiled.position.RuntimePositionPlan(rooms);
    }
    long tick;
    public long currentTick() { return tick; }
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
    public net.methanium.veiled.game.photography.PhotographRepository photographRepository(UUID matchId) {
        return photographs;
    }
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
            public void endMatch() { clearDefendingSpeaker(); }
            public void setNomineeGlow(UUID playerId, boolean glowing) {}
            public void setDefendingSpeaker(UUID playerId, double gain) {
                defendingSpeaker = playerId;
                defendingGain = gain;
            }
            public void clearDefendingSpeaker() {
                defendingSpeaker = null;
                defendingGain = 1.0D;
            }
            public void splash(UUID playerId, String title, String subtitle) {}
            public void splashAll(String title, String subtitle) { publicSplashes.add(new PublicSplash(title, subtitle)); }
            public void splashAll(String title, String subtitle, String argument) {}
            public void splashAll(String title, String subtitle, String argument,
                    net.methanium.veiled.network.notice.UiNoticePriority priority, String group) {
                publicSplashes.add(new PublicSplash(title, subtitle));
            }
        };
    }
    public MatchViews views(GameSession session) {
        return new MatchViews() {
            public void publish(UUID playerId) { publications.add(playerId); }
            public void publishAll() { allPublications++; }
            public void sessionEnded(UUID playerId) {}
        };
    }
}
