package net.methanium.veiled.game.session.contract;

import net.methanium.veiled.game.items.item.model.*;


import net.methanium.veiled.game.session.state.*;

import java.util.UUID;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.position.PlayerMovementPort;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.game.items.photography.PhotographRepository;

public interface MatchHost {
    default void requireOwnerThread() {}

    net.methanium.veiled.game.history.output.MatchHistoryOutput createJournal(GameSession session);
    default void openJournal(GameSession session, net.methanium.veiled.game.history.output.MatchHistoryOutput journal) {}
    default net.methanium.veiled.game.mechanics.resolution.ResolutionObserver resolutionObserver(UUID matchId) {
        return net.methanium.veiled.game.mechanics.resolution.ResolutionObserver.NONE;
    }
    default long resolutionNanosPerTick() { return 0; }
    default net.methanium.veiled.game.knowledge.information.domain.InformationCandidateStore informationCandidateStore() { return null; }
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
            java.util.Map<UUID, net.methanium.veiled.game.items.photography.PhotographyService.ExposureCompletion> completions) {
        return java.util.Set.of();
    }
    void initializeParticipant(UUID playerId, PositionRegion house);
    void prepareReconnectedParticipant(UUID playerId);
    void enforceRestrictedInventory(UUID playerId);
    void releaseParticipant(UUID playerId);
    default boolean tryReleaseParticipant(UUID playerId) {
        releaseParticipant(playerId);
        return true;
    }
    String runtimeWorldId();
    default PhotographRepository photographRepository(UUID matchId) {
        return new PhotographRepository() {
            private final java.util.Map<UUID, byte[]> images = new java.util.HashMap<>();
            @Override public StoredPhoto persist(UUID photoId, byte[] image,
                    net.methanium.veiled.game.items.photography.FilmState.Type filmType) {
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
    default void tickMatchAdapters(GameSession session) {}
    default void beginPhasePreparation(PhasePreparationRequest request) {}
    default boolean phasePrepared(PhasePreparationRequest request) { return true; }
    default void finishPhasePreparation(PhasePreparationRequest request, boolean committed) {}
}
