package net.methanium.veiled.game;

import java.util.UUID;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.game.item.MatchItem;
import net.methanium.veiled.position.PlayerMovementPort;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.game.photography.PhotographRepository;

public interface MatchHost {
    default net.methanium.veiled.journal.MatchJournal createJournal(GameSession session) {
        return net.methanium.veiled.journal.MatchJournal.inMemory(session);
    }
    default net.methanium.veiled.game.resolution.ResolutionObserver resolutionObserver(UUID matchId) {
        return net.methanium.veiled.game.resolution.ResolutionObserver.NONE;
    }
    RuntimePositionPlan runtimePositions();
    PlayerMovementPort movement();
    long currentTick();
    String playerName(UUID playerId);
    void beginEvening();
    default void pauseWorldTime() {}
    default void resumeWorldTime() {}
    void freezeAtMidnight();
    void beginMorning();
    default void deliverMatchItems(GameSession session, java.util.List<MatchItem> items) {}
    default void publishShopEvents(GameSession session) {}
    default void restoreMatchInventory(GameSession session, UUID playerId) {}
    default void reconcileMatchInventory(GameSession session, UUID playerId) {}
    default java.util.Set<UUID> synchronizeTransformedItems(GameSession session, java.util.Set<UUID> itemIds) {
        return java.util.Set.of();
    }
    default java.util.Set<UUID> deliverExposureCompletions(GameSession session,
            java.util.Map<UUID, net.methanium.veiled.game.photography.PhotographyService.ExposureCompletion> completions) {
        return java.util.Set.of();
    }
    void initializeParticipant(UUID playerId, PositionRegion house);
    void prepareReconnectedParticipant(UUID playerId);
    void enforceRestrictedInventory(UUID playerId);
    void releaseParticipant(UUID playerId);
    String runtimeWorldId();
    default PhotographRepository photographRepository(UUID matchId) {
        return new PhotographRepository() {
            private final java.util.Map<UUID, byte[]> images = new java.util.HashMap<>();
            @Override public StoredPhoto persist(UUID photoId, byte[] image,
                    net.methanium.veiled.game.photography.FilmState.Type filmType) {
                images.putIfAbsent(photoId, image.clone());
                byte[] stored = images.get(photoId);
                return new StoredPhoto(Integer.toHexString(java.util.Arrays.hashCode(stored)), stored.length);
            }
            @Override public byte[] read(UUID photoId) { return images.get(photoId).clone(); }
            @Override public void deleteAll() { images.clear(); }
        };
    }
    MatchPresentation presentation(GameSession session);
    MatchViews views(GameSession session);
    default void tickNavigation(GameSession session) {}
}
