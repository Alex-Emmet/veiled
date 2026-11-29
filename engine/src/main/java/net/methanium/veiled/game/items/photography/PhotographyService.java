package net.methanium.veiled.game.items.photography;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import net.methanium.veiled.game.session.state.*;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.transaction.ItemService;

public final class PhotographyService {
    public record ExposureCompletion(UUID playerId, UUID exposureId, UUID resultingItemId) {}
    private final PhotographRepository store;
    private final CameraEquipmentService equipment;
    private final ExposureCoordinator exposures;
    private final PhotographDevelopmentService development;

    public PhotographyService(UUID matchId, ItemService items, PhotographRepository store) {
        this.store = store;
        equipment = new CameraEquipmentService(items);
        development = new PhotographDevelopmentService(items, store);
        exposures = new ExposureCoordinator(matchId, items, store, equipment, development);
    }

    public void registerCamera(CameraState camera) { equipment.registerCamera(camera); }

    public void ensureCamera(CameraState camera) { equipment.ensureCamera(camera); }

    public boolean hasCamera(UUID cameraId) { return equipment.hasCamera(cameraId); }

    public void validateAttachment(UUID cameraId, int slot, ItemKind attachmentKind) {
        equipment.validateAttachment(cameraId, slot, attachmentKind);
    }

    public void validateAttachment(UUID cameraId, int slot, UUID attachmentId) {
        equipment.validateAttachment(cameraId, slot, attachmentId);
    }

    public void installAttachment(UUID cameraId, int slot, UUID itemId) {
        equipment.installAttachment(cameraId, slot, itemId);
    }

    public void applyAttachmentTransaction(UUID cameraId, int slot, UUID itemId,
            java.util.List<net.methanium.veiled.game.items.item.model.ItemMutation.Move> moves, long tick) {
        equipment.applyAttachmentTransaction(cameraId, slot, itemId, moves, tick);
    }

    public LensState lensForCamera(UUID cameraId) { return equipment.lensForCamera(cameraId); }

    public void installLens(UUID cameraId, UUID lensId, LensState lens) {
        equipment.installLens(cameraId, lensId, lens);
    }

    public void registerLens(UUID lensId, int minimumMm, int maximumMm) {
        equipment.registerLens(lensId, minimumMm, maximumMm);
    }

    public void installFilm(UUID cameraId, UUID filmId, FilmState.Type type) {
        equipment.installFilm(cameraId, filmId, type);
    }

    public void installFlashbulb(UUID cameraId, UUID flashbulbId) { equipment.installFlashbulb(cameraId, flashbulbId); }

    public FilmState initializeFilm(UUID filmId, FilmState.Type type) { return equipment.initializeFilm(filmId, type); }

    public FilmState ensureFilm(UUID filmId, FilmState.Type type) { return equipment.ensureFilm(filmId, type); }

    public PendingExposure beginExposure(UUID player, UUID cameraId, double focalLengthMm,
            boolean flash, MatchPhase phase, long tick) {
        return exposures.beginExposure(player, cameraId, focalLengthMm, flash, phase, tick);
    }

    public void recordCaptureMetadata(UUID exposureId, String dimension, double x, double y, double z,
            float yaw, float pitch, String phase, UUID targetEntityId) {
        exposures.recordCaptureMetadata(exposureId, dimension, x, y, z, yaw, pitch, phase, targetEntityId);
    }

    public UUID finishExposure(UUID playerId, UUID exposureId, byte[] image, long tick) throws IOException {
        return exposures.finishExposure(playerId, exposureId, image, tick);
    }

    public UploadPreparation prepareUpload(UUID actor, UUID exposureId, long tick) {
        return exposures.prepareUpload(actor, exposureId, tick);
    }

    public boolean uploadProcessing(UUID exposureId) { return exposures.uploadProcessing(exposureId); }

    public void releaseUploadReservation(PreparedExposure prepared) { exposures.releaseUploadReservation(prepared); }

    public boolean acceptStoredImage(PreparedExposure prepared, PhotographRepository.StoredPhoto stored, long tick) {
        return exposures.acceptStoredImage(prepared, stored, tick);
    }

    public UUID commitStoredExposure(UUID actor, UUID exposureId, long tick) {
        return exposures.commitStoredExposure(actor, exposureId, tick);
    }

    public UUID pollDiscardedPhoto() { return exposures.pollDiscardedPhoto(); }

    public void cancelExposure(UUID playerId, UUID exposureId) { exposures.cancelExposure(playerId, exposureId); }

    public void cancelPlayerExposures(UUID playerId) { exposures.cancelPlayerExposures(playerId); }

    public void expireExposures(long tick) { exposures.expireExposures(tick); }

    public void commitStoredExposures(long tick) { exposures.commitStoredExposures(tick); }

    public ExposureRecord exposure(UUID exposureId) { return exposures.exposure(exposureId); }

    public FilmState filmState(UUID filmId) { return equipment.filmState(filmId); }

    public double focalLengthMm(UUID cameraId) { return equipment.focalLengthMm(cameraId); }

    public void onNightStarted(long tick) {
        openDevelopmentWindow(tick);
        developEligiblePhotographs(tick);
    }

    public void openDevelopmentWindow(long tick) { development.openDevelopmentWindow(tick); }

    public boolean developInstantly(UUID player, UUID developerId, UUID cassetteId, long tick) {
        return development.developInstantly(player, developerId, cassetteId, tick);
    }

    public void developEligiblePhotographs(long tick) {
        advanceDevelopment(tick, new net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget(Long.MAX_VALUE));
    }

    public void advanceDevelopment(long tick, net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget budget) {
        development.advance(tick, budget);
    }

    public Set<UUID> changedPhotographItems() { return development.changedPhotographItems(); }

    public void acknowledgeChangedPhotographItems(Set<UUID> itemIds) {
        development.acknowledgeChangedPhotographItems(itemIds);
    }

    public Map<UUID, ExposureCompletion> pendingExposureCompletions() { return exposures.pendingExposureCompletions(); }

    public void acknowledgeExposureCompletions(Set<UUID> exposureIds) {
        exposures.acknowledgeExposureCompletions(exposureIds);
    }

    public byte[] readDevelopedPhoto(UUID player, UUID photographItemId) throws IOException {
        return development.readDevelopedPhoto(player, photographItemId);
    }

    public PhotoRecord developedPhoto(UUID player, UUID photographItemId) {
        return development.developedPhoto(player, photographItemId);
    }

    public void cancelAllExposures() { exposures.cancelAllExposures(); }

    public PhotographRepository repository() { return store; }

    public void cleanup() throws IOException {
        exposures.cancelAllExposures();
        exposures.clearIdempotencyRecords();
        store.deleteAll();
    }

    public PhotographRepository detachCleanup() {
        exposures.cancelAllExposures();
        store.detach();
        exposures.clearIdempotencyRecords();
        return store;
    }
}
