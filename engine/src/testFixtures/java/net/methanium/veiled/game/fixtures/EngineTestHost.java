package net.methanium.veiled.game.fixtures;

import net.methanium.veiled.game.session.contract.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.contract.MatchHost;
import net.methanium.veiled.game.session.contract.MatchPresentation;
import net.methanium.veiled.game.session.contract.MatchViews;

import java.util.UUID;
import net.methanium.veiled.game.history.output.FinalHistorySnapshot;
import net.methanium.veiled.game.session.ending.MatchEndPresentation;

import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.PlayerMovementPort;
import net.methanium.veiled.position.PreparedPositionChange;

public class EngineTestHost implements MatchHost {
    private final net.methanium.veiled.game.items.photography.PhotographRepository photographs =
        new net.methanium.veiled.game.items.photography.PhotographRepository() {
            private final java.util.Map<UUID, byte[]> images = new java.util.HashMap<>();
            public StoredPhoto persist(UUID id, byte[] bytes, net.methanium.veiled.game.items.photography.FilmState.Type type) {
                images.putIfAbsent(id, bytes.clone());
                byte[] stored = images.get(id);
                return new StoredPhoto(Integer.toHexString(java.util.Arrays.hashCode(stored)), stored.length);
            }
            public byte[] read(UUID id) { return images.get(id).clone(); }
            public void deleteAll() { images.clear(); }
        };
    public record PublicSplash(String title, String subtitle) {}
    public final java.util.List<PublicSplash> publicSplashes = new java.util.ArrayList<>();
    public final java.util.List<UUID> publications = new java.util.ArrayList<>();
    public int allPublications;
    private final java.util.Set<UUID> revealed = new java.util.HashSet<>();
    public UUID defendingSpeaker;
    public double defendingGain = 1.0D;
    private final PlayerMovementPort movement = new PlayerMovementPort() {
        public boolean online(UUID player) { return false; }
        public boolean readyForContainment(UUID player) { return false; }
        public PreparedPositionChange preparePositionState(UUID player, net.methanium.veiled.position.PositionState state) {
            return PreparedPositionChange.once(() -> {}, () -> clearValidPosition(player), installed -> {});
        }
        public PreparedPositionChange preparePositionRelease(UUID player) {
            return preparePositionState(player, null);
        }
        public void validatePlacement(UUID player, net.methanium.veiled.position.PositionAssignment assignment) {}
        public boolean inside(UUID player, net.methanium.veiled.position.PositionConstraint constraint) { return false; }
        public void rememberValidPosition(UUID player) {}
        public void clearValidPosition(UUID player) {}
        public void restoreLastValidPosition(UUID player, PositionRegion fallback, net.methanium.veiled.position.CorrectionReason reason) {}
        public void teleport(UUID player, PositionRegion region, net.methanium.veiled.position.CorrectionReason reason) {}
    };

    public PlayerMovementPort movement() { return movement; }
    public net.methanium.veiled.position.RuntimePositionPlan runtimePositions() {
        var rooms = new java.util.HashMap<Integer, net.methanium.veiled.spatial.geometry.AcousticRoomId>();
        for (int i = 0; i < 20; i++) rooms.put(i, new net.methanium.veiled.spatial.geometry.AcousticRoomId(i));
        return new net.methanium.veiled.position.RuntimePositionPlan(rooms);
    }
    public long tick;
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
    public net.methanium.veiled.game.items.photography.PhotographRepository photographRepository(UUID matchId) {
        return photographs;
    }
    public net.methanium.veiled.game.history.output.MatchHistoryOutput createJournal(GameSession session) {
        return net.methanium.veiled.game.history.output.MatchHistoryOutput.NONE;
    }
    protected interface EndingPresentation {
        void sealHistory(FinalHistorySnapshot history);
        boolean historySealed();
        MatchEndPresentation prepareMatchEnd();
    }

    protected EndingPresentation endingPresentation(GameSession session) {
        return new EndingPresentation() {
            private FinalHistorySnapshot sealed;

            public void sealHistory(FinalHistorySnapshot history) { sealed = history; }
            public boolean historySealed() { return sealed != null; }
            public MatchEndPresentation prepareMatchEnd() {
                return sealed == null ? null : new MatchEndPresentation("engine-test-result", 0, true);
            }
        };
    }

    public MatchPresentation presentation(GameSession session) {
        return new MatchPresentation() {
            private final EndingPresentation result = endingPresentation(session);
            public void sealHistory(FinalHistorySnapshot history) { result.sealHistory(history); }
            public boolean historySealed() { return result.historySealed(); }
            public MatchEndPresentation prepareMatchEnd() { return result.prepareMatchEnd(); }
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
            public void noticeAll(net.methanium.veiled.game.session.contract.MatchNotice notice) {
                publicSplashes.add(new PublicSplash(notice.titleKey(), notice.subtitleKey()));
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
