package net.methanium.veiled.game.items.photography;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import net.methanium.veiled.game.session.state.*;

import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.SequencedSet;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import net.methanium.veiled.game.items.item.model.MatchItem;

import net.methanium.veiled.game.items.photography.PhotographyService.ExposureCompletion;

final class ExposureCoordinator {
    private final UUID matchId;
    private final ItemService items;
    private final PhotographRepository store;
    private final CameraEquipmentService equipment;
    private final PhotographDevelopmentService development;
    private static final long EXPOSURE_TIMEOUT_TICKS = 200;
    private final Map<UUID, PendingExposure> exposures = new HashMap<>();
    private final Map<UUID, UUID> pendingByCamera = new HashMap<>();
    private final Map<UUID, UUID> completed = new HashMap<>();
    private final Map<UUID, UUID> photoByExposure = new HashMap<>();
    private final Map<UUID, UUID> cassetteByExposure = new HashMap<>();
    private final Map<UUID, ExposureRecord> exposureRecords = new HashMap<>();
    private final Map<UUID, CaptureMetadata> captureMetadata = new HashMap<>();
    private final Map<UUID, Long> recoveryAttemptedAt = new HashMap<>();
    private final Map<UUID, ExposureCompletion> exposureCompletions = new HashMap<>();
    private final Map<UUID, PreparedExposure> uploads = new HashMap<>();
    private final Map<UUID, PreparedExposure> storedReservations = new HashMap<>();
    private final SequencedSet<UUID> discardedPhotos = new LinkedHashSet<>();

    ExposureCoordinator(UUID matchId, ItemService items, PhotographRepository store,
            CameraEquipmentService equipment, PhotographDevelopmentService development) {
        this.matchId = matchId;
        this.items = items;
        this.store = store;
        this.equipment = equipment;
        this.development = development;
    }

    public PendingExposure beginExposure(UUID player, UUID cameraId, double focalLengthMm,
            boolean flash, MatchPhase phase, long tick) {
        if (!Double.isFinite(focalLengthMm)) throw new IllegalArgumentException("Invalid focal length");
        CameraState camera = equipment.requireCamera(cameraId);
        equipment.requireHeld(cameraId, player, ItemKind.CAMERA);
        if (pendingByCamera.containsKey(cameraId)) throw new CameraRejectedException(CameraRejectionReason.EXPOSURE_PENDING);
        if (items.containers().itemAt(items, cameraId, 0) == null) {
            throw new CameraRejectedException(CameraRejectionReason.NO_LENS);
        }
        if (items.containers().itemAt(items, cameraId, 1) == null) {
            throw new CameraRejectedException(CameraRejectionReason.NO_FILM);
        }
        UUID lensId = equipment.requireAttachment(cameraId, 0, ItemKind.LENS);
        UUID filmId = equipment.requireAttachment(cameraId, 1, null);
        UUID flashbulbId = items.containers().itemAt(items, cameraId, 2);
        LensState lens = equipment.requireLens(lensId);
        FilmState film = equipment.requireFilm(filmId);
        equipment.requireContained(cameraId, filmId, 1, film.type() == FilmState.Type.BLACK_AND_WHITE
            ? ItemKind.FILM_BW : ItemKind.FILM_COLOR);
        if (film.remainingExposures() == 0) throw new CameraRejectedException(CameraRejectionReason.FILM_EXHAUSTED);
        if (flash && flashbulbId == null) throw new CameraRejectedException(CameraRejectionReason.NO_FLASH);
        if (flash) {
            equipment.requireContained(cameraId, flashbulbId, 2, ItemKind.FLASHBULB);
        }
        double focal = lens.clamp(focalLengthMm);
        equipment.setFocalLength(cameraId, focal);
        PendingExposure exposure = new PendingExposure(UUID.randomUUID(), player, cameraId, filmId,
            lensId, focal, flash, tick);
        exposures.put(exposure.exposureId(), exposure);
        pendingByCamera.put(cameraId, exposure.exposureId());
        exposureRecords.put(exposure.exposureId(), new ExposureRecord(exposure.exposureId(), player, cameraId,
            filmId, UUID.randomUUID(), UUID.randomUUID(), ExposureStatus.RESERVED));
        return exposure;
    }

    public void recordCaptureMetadata(UUID exposureId, String dimension, double x, double y, double z,
            float yaw, float pitch, String phase, UUID targetEntityId) {
        if (!exposures.containsKey(exposureId)) throw new IllegalArgumentException("Unknown exposure");
        captureMetadata.put(exposureId, new CaptureMetadata(dimension, x, y, z, yaw, pitch, phase, targetEntityId));
    }

    public UUID finishExposure(UUID playerId, UUID exposureId, byte[] image, long tick) throws IOException {
        ExposureRecord record = exposureRecords.get(exposureId);
        if (record != null && !record.photographer().equals(playerId)) {
            throw new IllegalArgumentException("Exposure belongs to another player");
        }
        UUID alreadyCompleted = completed.get(exposureId);
        if (alreadyCompleted != null) return alreadyCompleted;
        PendingExposure exposure = exposures.get(exposureId);
        if (exposure == null) throw new IllegalArgumentException("Unknown or expired exposure");
        if (!exposure.playerId().equals(playerId)) throw new IllegalArgumentException("Exposure belongs to another player");
        if (record == null || record.status() == ExposureStatus.CANCELLED) {
            throw new IllegalStateException("Exposure is no longer active");
        }
        if (record.status() == ExposureStatus.COMMITTED) return record.cassetteId();
        boolean recoveringStoredImage = record.status() == ExposureStatus.IMAGE_STORED;
        FilmState film = equipment.requireFilm(exposure.filmId());
        UUID photoId = record.photoId();
        String imageHash;
        if (record.status() == ExposureStatus.IMAGE_STORED) {
            imageHash = record.storedImageHash();
            if (imageHash == null) throw new IllegalStateException("Stored exposure has no image hash");
        } else {
            PhotographRepository.StoredPhoto stored = store.persist(photoId, playerId, image, film.type());
            imageHash = stored.contentHash();
        }
        record = new ExposureRecord(record.exposureId(), record.photographer(), record.cameraId(), record.filmId(),
            record.photoId(), record.cassetteId(), ExposureStatus.IMAGE_STORED, imageHash);
        exposureRecords.put(exposureId, record);
        return commitStoredExposure(playerId, exposureId, tick, recoveringStoredImage);
    }

    public UploadPreparation prepareUpload(UUID actor, UUID exposureId, long tick) {
        ExposureRecord record = exposure(exposureId);
        if (!record.photographer().equals(actor)) throw new IllegalArgumentException("Exposure belongs to another player");
        if (record.status() == ExposureStatus.COMMITTED) return new UploadPreparation.Completed(record.cassetteId());
        if (record.status() == ExposureStatus.IMAGE_STORED) return new UploadPreparation.Stored(exposureId);
        PendingExposure pending = exposures.get(exposureId);
        if (record.status() != ExposureStatus.RESERVED || pending == null)
            throw new IllegalStateException("Exposure is no longer active");
        if (tick - pending.requestTick() >= EXPOSURE_TIMEOUT_TICKS) {
            removeExposure(exposureId);
            throw new IllegalStateException("Exposure expired");
        }
        PreparedExposure existing = uploads.get(exposureId);
        if (existing != null) return new UploadPreparation.Processing(existing.token());
        equipment.requireHeld(pending.cameraId(), actor, ItemKind.CAMERA);
        FilmState film = equipment.requireFilm(pending.filmId());
        equipment.requireContained(pending.cameraId(), pending.filmId(), 1,
            film.type() == FilmState.Type.BLACK_AND_WHITE ? ItemKind.FILM_BW : ItemKind.FILM_COLOR);
        PreparedExposure prepared = new PreparedExposure(matchId, actor, exposureId, record.photoId(),
            UUID.randomUUID(), film.type(), items.require(pending.cameraId()).revision(), items.require(pending.filmId()).revision());
        uploads.put(exposureId, prepared);
        return new UploadPreparation.Start(prepared);
    }

    public boolean uploadProcessing(UUID exposureId) { return uploads.containsKey(exposureId); }

    public void releaseUploadReservation(PreparedExposure prepared) {
        uploads.remove(prepared.exposureId(), prepared);
    }

    public boolean acceptStoredImage(PreparedExposure prepared, PhotographRepository.StoredPhoto stored, long tick) {
        PendingExposure pending = exposures.get(prepared.exposureId());
        ExposureRecord record = exposureRecords.get(prepared.exposureId());
        if (!prepared.matchId().equals(matchId) || !prepared.equals(uploads.get(prepared.exposureId()))
                || pending == null || record == null || record.status() != ExposureStatus.RESERVED
                || !record.photographer().equals(prepared.photographer()) || !record.photoId().equals(prepared.photoId())
                || tick - pending.requestTick() >= EXPOSURE_TIMEOUT_TICKS) {
            releaseUploadReservation(prepared);
            if (pending != null && tick - pending.requestTick() >= EXPOSURE_TIMEOUT_TICKS) removeExposure(prepared.exposureId());
            return false;
        }
        try {
            equipment.requireHeld(pending.cameraId(), prepared.photographer(), ItemKind.CAMERA);
            equipment.requireContained(pending.cameraId(), pending.filmId(), 1,
                prepared.filmType() == FilmState.Type.BLACK_AND_WHITE ? ItemKind.FILM_BW : ItemKind.FILM_COLOR);
            if (items.require(pending.cameraId()).revision() != prepared.cameraRevision()
                    || items.require(pending.filmId()).revision() != prepared.filmRevision()
                    || equipment.requireFilm(pending.filmId()).type() != prepared.filmType()) throw new IllegalStateException("Item changed");
        } catch (ItemCommitFailureException fatal) {
            throw fatal;
        } catch (RuntimeException changed) {
            removeExposure(prepared.exposureId());
            return false;
        }
        releaseUploadReservation(prepared);
        storedReservations.put(prepared.exposureId(), prepared);
        exposureRecords.put(prepared.exposureId(), new ExposureRecord(record.exposureId(), record.photographer(),
            record.cameraId(), record.filmId(), record.photoId(), record.cassetteId(), ExposureStatus.IMAGE_STORED,
            stored.contentHash()));
        return true;
    }

    public UUID commitStoredExposure(UUID actor, UUID exposureId, long tick) {
        ExposureRecord record = exposure(exposureId);
        if (!record.photographer().equals(actor)) throw new IllegalArgumentException("Exposure belongs to another player");
        if (record.status() == ExposureStatus.COMMITTED) return record.cassetteId();
        return commitStoredExposure(actor, exposureId, tick, true);
    }

    public UUID pollDiscardedPhoto() {
        return discardedPhotos.isEmpty() ? null : discardedPhotos.removeFirst();
    }

    private UUID commitStoredExposure(UUID playerId, UUID exposureId, long tick, boolean recoveringStoredImage) {
        ExposureRecord record = exposureRecords.get(exposureId);
        PendingExposure exposure = exposures.get(exposureId);
        if (record == null || exposure == null || record.status() != ExposureStatus.IMAGE_STORED
                || !record.photographer().equals(playerId)) {
            throw new IllegalStateException("Stored exposure is no longer active");
        }
        FilmState film = equipment.requireFilm(exposure.filmId());
        PreparedExposure prepared = storedReservations.get(exposureId);
        if (prepared != null) {
            try {
                equipment.requireHeld(exposure.cameraId(), playerId, ItemKind.CAMERA);
                equipment.requireContained(exposure.cameraId(), exposure.filmId(), 1,
                    prepared.filmType() == FilmState.Type.BLACK_AND_WHITE ? ItemKind.FILM_BW : ItemKind.FILM_COLOR);
                if (items.require(exposure.cameraId()).revision() != prepared.cameraRevision()
                        || items.require(exposure.filmId()).revision() != prepared.filmRevision()
                        || film.type() != prepared.filmType()) throw new IllegalStateException("Exposure items changed");
            } catch (ItemCommitFailureException fatal) {
                throw fatal;
            } catch (RuntimeException changed) {
                storedReservations.remove(exposureId);
                discardedPhotos.add(record.photoId());
                removeExposure(exposureId);
                exposureRecords.put(exposureId, new ExposureRecord(record.exposureId(), record.photographer(),
                    record.cameraId(), record.filmId(), record.photoId(), record.cassetteId(), ExposureStatus.CANCELLED));
                throw changed;
            }
        }
        UUID photoId = record.photoId();
        String imageHash = record.storedImageHash();
        if (imageHash == null) throw new IllegalStateException("Stored exposure has no image hash");
        CaptureMetadata captured = captureMetadata.get(exposureId);
        CaptureMetadata metadata = captured == null ? CaptureMetadata.EMPTY : captured;
        PhotoRecord photo = new PhotoRecord(photoId, matchId, exposure.playerId(), exposure.requestTick(),
            film.type(), exposure.cameraId(), exposure.lensId(), exposure.focalLengthMm(), imageHash, false,
            metadata.dimension(), metadata.x(), metadata.y(), metadata.z(), metadata.yaw(), metadata.pitch(),
            metadata.phase(), metadata.targetEntityId());
        UUID cassetteId = record.cassetteId();
        FilmState consumed = film.consumeExposure();
        MatchItem cameraItem = items.require(exposure.cameraId());
        MatchItem filmItem = items.require(film.filmId());
        ItemMutation filmMutation = consumed.remainingExposures() == 0
            ? new ItemMutation.Move(filmItem.id(), new ItemLocation.Consumed(), filmItem.revision())
            : new ItemMutation.SetUses(filmItem.id(), consumed.remainingExposures());
        ExposureRecord committedRecord = new ExposureRecord(record.exposureId(), record.photographer(),
            record.cameraId(), record.filmId(), record.photoId(), record.cassetteId(), ExposureStatus.COMMITTED,
            imageHash);
        PreparedItemCompanion filmConsumption = equipment.prepareFilmConsumption(film, consumed);
        PreparedItemCompanion photoRegistration = development.prepareCapturedPhoto(photo, cassetteId);
        items.applyAndCreate(List.of(filmMutation), List.of(new ItemCreation(cassetteId, ItemKind.CASSETTE,
            new ItemLocation.Delivery(exposure.playerId(), new DeliveryTarget.AtPlayer(exposure.playerId())), 0)),
            tick, new PreparedItemCompanion() {
                @Override
                public void validateCurrent() {
                    if (exposureRecords.get(exposureId) != record || exposures.get(exposureId) != exposure
                            || storedReservations.get(exposureId) != prepared || captureMetadata.get(exposureId) != captured
                            || !exposureId.equals(pendingByCamera.get(exposure.cameraId()))
                            || items.require(cameraItem.id()) != cameraItem || items.require(filmItem.id()) != filmItem) {
                        throw new IllegalStateException("Stored exposure changed before settlement");
                    }
                    filmConsumption.validateCurrent();
                    photoRegistration.validateCurrent();
                }

                @Override
                public void applyPrepared() {
                    filmConsumption.applyPrepared();
                    photoRegistration.applyPrepared();
                    markCommitted(committedRecord, exposure);
                }
            });
        if (recoveringStoredImage) {
            exposureCompletions.put(exposureId,
                new ExposureCompletion(playerId, exposureId, cassetteId));
        }
        development.developIfEligible(cassetteId, tick);
        return cassetteId;
    }

    public void cancelExposure(UUID playerId, UUID exposureId) {
        PendingExposure pending = exposures.remove(exposureId);
        if (pending == null) return;
        if (!pending.playerId().equals(playerId)) {
            exposures.put(exposureId, pending);
            throw new IllegalArgumentException("Exposure belongs to another player");
        }
        ExposureRecord record = exposureRecords.get(exposureId);
        if (record != null && record.status() == ExposureStatus.IMAGE_STORED) {
            exposures.put(exposureId, pending);
            throw new IllegalStateException("Stored exposure must finish committing");
        }
        if (record != null) exposureRecords.put(exposureId, new ExposureRecord(record.exposureId(), record.photographer(),
            record.cameraId(), record.filmId(), record.photoId(), record.cassetteId(), ExposureStatus.CANCELLED));
        uploads.remove(exposureId);
        captureMetadata.remove(exposureId);
        pendingByCamera.remove(pending.cameraId());
    }

    public void cancelPlayerExposures(UUID playerId) {
        exposures.values().stream().filter(exposure -> exposure.playerId().equals(playerId))
            .filter(exposure -> exposureRecords.get(exposure.exposureId()).status() == ExposureStatus.RESERVED)
            .map(PendingExposure::exposureId).toList().forEach(this::removeExposure);
    }

    public void expireExposures(long tick) {
        development.retryPendingDevelopments(tick);
        commitStoredExposures(tick, true);
        exposures.values().stream().filter(exposure -> exposureRecords.get(exposure.exposureId()).status() == ExposureStatus.RESERVED)
            .filter(exposure -> tick - exposure.requestTick() >= EXPOSURE_TIMEOUT_TICKS)
            .map(PendingExposure::exposureId).toList().forEach(this::removeExposure);
    }

    public void commitStoredExposures(long tick) {
        commitStoredExposures(tick, false);
    }

    private void commitStoredExposures(long tick, boolean timedOutOnly) {
        exposures.values().stream()
            .filter(exposure -> exposureRecords.get(exposure.exposureId()).status() == ExposureStatus.IMAGE_STORED)
            .filter(exposure -> !timedOutOnly || tick - exposure.requestTick() >= EXPOSURE_TIMEOUT_TICKS)
            .filter(exposure -> tick - recoveryAttemptedAt.getOrDefault(exposure.exposureId(), tick - 20) >= 20)
            .toList().forEach(exposure -> {
                try {
                    commitStoredExposure(exposure.playerId(), exposure.exposureId(), tick, true);
                } catch (ItemCommitFailureException fatal) {
                    throw fatal;
                } catch (RuntimeException failure) {
                    if (exposures.containsKey(exposure.exposureId())) recoveryAttemptedAt.put(exposure.exposureId(), tick);
                    String message = timedOutOnly
                        ? "Photograph recovery failed for match " + matchId + ", camera " + exposure.cameraId()
                            + ", exposure " + exposure.exposureId()
                        : "Stored photograph commit failed for " + exposure.exposureId();
                    System.getLogger(PhotographyService.class.getName()).log(System.Logger.Level.ERROR, message, failure);
                }
            });
    }

    private void removeExposure(UUID exposureId) {
        uploads.remove(exposureId);
        PendingExposure pending = exposures.remove(exposureId);
        if (pending != null) pendingByCamera.remove(pending.cameraId(), exposureId);
        captureMetadata.remove(exposureId);
        ExposureRecord record = exposureRecords.get(exposureId);
        if (record != null && record.status() == ExposureStatus.RESERVED) {
            exposureRecords.put(exposureId, new ExposureRecord(record.exposureId(), record.photographer(), record.cameraId(),
                record.filmId(), record.photoId(), record.cassetteId(), ExposureStatus.CANCELLED));
        }
    }

    public ExposureRecord exposure(UUID exposureId) {
        ExposureRecord record = exposureRecords.get(exposureId);
        if (record == null) throw new IllegalArgumentException("Unknown exposure");
        return record;
    }

    public Map<UUID, ExposureCompletion> pendingExposureCompletions() {
        return Map.copyOf(exposureCompletions);
    }

    public void acknowledgeExposureCompletions(Set<UUID> exposureIds) {
        exposureCompletions.keySet().removeAll(exposureIds);
    }

    public void cancelAllExposures() {
        uploads.clear();
        storedReservations.clear();
        exposures.clear();
        captureMetadata.clear();
        pendingByCamera.clear();
        exposureRecords.replaceAll((id, record) -> record.status() == ExposureStatus.COMMITTED
            ? record : new ExposureRecord(record.exposureId(), record.photographer(), record.cameraId(), record.filmId(),
                record.photoId(), record.cassetteId(), ExposureStatus.CANCELLED));
    }

    private void markCommitted(ExposureRecord record, PendingExposure exposure) {
        UUID exposureId = record.exposureId();
        photoByExposure.put(exposureId, record.photoId());
        cassetteByExposure.put(exposureId, record.cassetteId());
        completed.put(exposureId, record.cassetteId());
        exposureRecords.put(exposureId, record);
        exposures.remove(exposureId);
        captureMetadata.remove(exposureId);
        recoveryAttemptedAt.remove(exposureId);
        storedReservations.remove(exposureId);
        pendingByCamera.remove(exposure.cameraId());
    }

    void clearIdempotencyRecords() {
        exposureRecords.clear();
        photoByExposure.clear();
        cassetteByExposure.clear();
        completed.clear();
    }

    private record CaptureMetadata(String dimension, double x, double y, double z,
            float yaw, float pitch, String phase, UUID targetEntityId) {
        private static final CaptureMetadata EMPTY = new CaptureMetadata("", 0, 0, 0, 0, 0, "", null);
    }
}
