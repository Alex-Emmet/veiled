package net.methanium.veiled.game.photography;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.item.ItemKind;
import net.methanium.veiled.game.item.ItemLocation;
import net.methanium.veiled.game.item.ItemService;
import net.methanium.veiled.game.item.MatchItem;

public final class PhotographyService {
    public record ExposureCompletion(UUID playerId, UUID exposureId, UUID resultingItemId) {}
    private static final long EXPOSURE_TIMEOUT_TICKS = 200;
    private final UUID matchId;
    private final ItemService items;
    private final PhotographRepository store;
    private final Map<UUID, CameraState> cameras = new HashMap<>();
    private final Map<UUID, LensState> lenses = new HashMap<>();
    private final Map<UUID, FilmState> films = new HashMap<>();
    private final Map<UUID, PhotoRecord> photos = new HashMap<>();
    private final Map<UUID, UUID> cassettePhotos = new HashMap<>();
    private final Map<UUID, PendingExposure> exposures = new HashMap<>();
    private final Map<UUID, UUID> pendingByCamera = new HashMap<>();
    private final Map<UUID, UUID> completed = new HashMap<>();
    private final Map<UUID, UUID> photoByExposure = new HashMap<>();
    private final Map<UUID, UUID> cassetteByExposure = new HashMap<>();
    private final Map<UUID, ExposureRecord> exposureRecords = new HashMap<>();
    private final Map<UUID, CaptureMetadata> captureMetadata = new HashMap<>();
    private final Map<UUID, Long> recoveryAttemptedAt = new HashMap<>();
    private long lastDevelopmentCutoffTick = Long.MIN_VALUE;
    private final Set<UUID> changedPhotographItems = new HashSet<>();
    private final Set<UUID> pendingDevelopmentRetries = new HashSet<>();
    private final Map<UUID, Long> developmentRetryAttemptedAt = new HashMap<>();
    private final Map<UUID, String> developmentFailureReasons = new HashMap<>();
    private final Map<UUID, ExposureCompletion> exposureCompletions = new HashMap<>();
    private final Map<UUID, PreparedExposure> uploads = new HashMap<>();
    private final Map<UUID, PreparedExposure> storedReservations = new HashMap<>();
    private final Set<UUID> discardedPhotos = new HashSet<>();

    public PhotographyService(UUID matchId, ItemService items, PhotographRepository store) {
        this.matchId = matchId;
        this.items = items;
        this.store = store;
    }

    public void registerCamera(CameraState camera) {
        if (items.require(camera.cameraId()).kind() != ItemKind.CAMERA || cameras.putIfAbsent(camera.cameraId(), camera) != null) {
            throw new IllegalStateException("Camera is already registered or has the wrong item kind");
        }
    }

    public void ensureCamera(CameraState camera) {
        if (items.require(camera.cameraId()).kind() != ItemKind.CAMERA) {
            throw new IllegalArgumentException("Camera item has the wrong kind");
        }
        cameras.putIfAbsent(camera.cameraId(), camera);
    }

    public boolean hasCamera(UUID cameraId) { return cameras.containsKey(cameraId); }

    public void validateAttachment(UUID cameraId, int slot, ItemKind attachmentKind) {
        requireCamera(cameraId);
        if (!items.containers().accepts(ItemKind.CAMERA, slot, attachmentKind)) {
            throw new IllegalArgumentException("Attachment is incompatible with the camera slot");
        }
    }

    public void validateAttachment(UUID cameraId, int slot, UUID attachmentId) {
        MatchItem attachment = items.require(attachmentId);
        validateAttachment(cameraId, slot, attachment.kind());
        switch (slot) {
            case 0 -> requireRegisteredLens(attachmentId);
            case 1 -> {
                FilmState existing = films.get(attachmentId);
                FilmState.Type expected = attachment.kind() == ItemKind.FILM_BW
                    ? FilmState.Type.BLACK_AND_WHITE : FilmState.Type.COLOR;
                if (existing != null && existing.type() != expected) {
                    throw new IllegalStateException("Film type changed");
                }
            }
            case 2 -> { }
            default -> throw new IllegalArgumentException("Invalid camera attachment slot");
        }
    }

    public void installAttachment(UUID cameraId, int slot, UUID itemId) {
        MatchItem attachment = items.require(itemId);
        validateAttachment(cameraId, slot, itemId);
        switch (slot) {
            case 0 -> installLens(cameraId, itemId, requireRegisteredLens(itemId));
            case 1 -> installFilm(cameraId, itemId, attachment.kind() == ItemKind.FILM_BW
                ? FilmState.Type.BLACK_AND_WHITE : FilmState.Type.COLOR);
            case 2 -> installFlashbulb(cameraId, itemId);
            default -> throw new IllegalArgumentException("Invalid camera attachment slot");
        }
    }

    public void applyAttachmentTransaction(UUID cameraId, int slot, UUID itemId,
            java.util.List<net.methanium.veiled.game.item.ItemMutation.Move> moves, long tick) {
        MatchItem attachment = items.require(itemId);
        validateAttachment(cameraId, slot, itemId);
        LensState lens = slot == 0 ? requireRegisteredLens(itemId) : null;
        FilmState.Type filmType = slot == 1
            ? attachment.kind() == ItemKind.FILM_BW ? FilmState.Type.BLACK_AND_WHITE : FilmState.Type.COLOR
            : null;
        if (filmType != null) {
            FilmState existing = films.get(itemId);
            if (existing != null && existing.type() != filmType) throw new IllegalStateException("Film type changed");
        }
        items.applyAndCreate(moves, java.util.List.of(), tick, () -> {
            switch (slot) {
                case 0 -> {
                    lenses.putIfAbsent(itemId, lens);
                    CameraState camera = requireCamera(cameraId);
                    cameras.put(cameraId, new CameraState(cameraId, lens.clamp(camera.focalLengthMm())));
                }
                case 1 -> ensureFilm(itemId, filmType);
                case 2 -> { }
                default -> throw new IllegalArgumentException("Invalid camera attachment slot");
            }
        });
    }

    public LensState lensForCamera(UUID cameraId) {
        if (items.containers().itemAt(items, cameraId, 0) == null) {
            throw new CameraRejectedException(CameraRejectionReason.NO_LENS);
        }
        UUID lensId = requireAttachment(cameraId, 0, ItemKind.LENS);
        return requireLens(lensId);
    }

    public void installLens(UUID cameraId, UUID lensId, LensState lens) {
        requireContained(cameraId, lensId, 0, ItemKind.LENS);
        CameraState camera = requireCamera(cameraId);
        LensState existing = lenses.get(lensId);
        if (existing != null && !existing.equals(lens)) throw new IllegalStateException("Lens state changed");
        lenses.put(lensId, lens);
        cameras.put(cameraId, new CameraState(cameraId, lens.clamp(camera.focalLengthMm())));
    }

    public void registerLens(UUID lensId, int minimumMm, int maximumMm) {
        if (items.require(lensId).kind() != ItemKind.LENS) throw new IllegalArgumentException("Item is not a lens");
        LensState proposed = new LensState(minimumMm, maximumMm);
        LensState existing = lenses.putIfAbsent(lensId, proposed);
        if (existing != null && !existing.equals(proposed)) throw new IllegalStateException("Lens definition changed");
    }

    public void installFilm(UUID cameraId, UUID filmId, FilmState.Type type) {
        requireContained(cameraId, filmId, 1, type == FilmState.Type.BLACK_AND_WHITE ? ItemKind.FILM_BW : ItemKind.FILM_COLOR);
        ensureFilm(filmId, type);
    }

    public void installFlashbulb(UUID cameraId, UUID flashbulbId) {
        requireContained(cameraId, flashbulbId, 2, ItemKind.FLASHBULB);
    }

    public FilmState initializeFilm(UUID filmId, FilmState.Type type) {
        if (films.containsKey(filmId)) throw new IllegalStateException("Film already initialized");
        FilmState state = new FilmState(filmId, type, items.require(filmId).remainingUses());
        films.put(filmId, state);
        return state;
    }

    public FilmState ensureFilm(UUID filmId, FilmState.Type type) {
        FilmState existing = films.get(filmId);
        if (existing != null) {
            if (existing.type() != type) throw new IllegalStateException("Film type changed");
            return existing;
        }
        return initializeFilm(filmId, type);
    }

    public PendingExposure beginExposure(UUID player, UUID cameraId, double focalLengthMm,
            boolean flash, MatchPhase phase, long tick) {
        if (!Double.isFinite(focalLengthMm)) throw new IllegalArgumentException("Invalid focal length");
        CameraState camera = requireCamera(cameraId);
        requireHeld(cameraId, player, ItemKind.CAMERA);
        if (pendingByCamera.containsKey(cameraId)) throw new CameraRejectedException(CameraRejectionReason.EXPOSURE_PENDING);
        if (items.containers().itemAt(items, cameraId, 0) == null) {
            throw new CameraRejectedException(CameraRejectionReason.NO_LENS);
        }
        if (items.containers().itemAt(items, cameraId, 1) == null) {
            throw new CameraRejectedException(CameraRejectionReason.NO_FILM);
        }
        UUID lensId = requireAttachment(cameraId, 0, ItemKind.LENS);
        UUID filmId = requireAttachment(cameraId, 1, null);
        UUID flashbulbId = items.containers().itemAt(items, cameraId, 2);
        LensState lens = requireLens(lensId);
        FilmState film = requireFilm(filmId);
        requireContained(cameraId, filmId, 1, film.type() == FilmState.Type.BLACK_AND_WHITE
            ? ItemKind.FILM_BW : ItemKind.FILM_COLOR);
        if (film.remainingExposures() == 0) throw new CameraRejectedException(CameraRejectionReason.FILM_EXHAUSTED);
        if (flash && flashbulbId == null) throw new CameraRejectedException(CameraRejectionReason.NO_FLASH);
        if (flash) {
            requireContained(cameraId, flashbulbId, 2, ItemKind.FLASHBULB);
        }
        double focal = lens.clamp(focalLengthMm);
        cameras.put(cameraId, new CameraState(cameraId, focal));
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
        FilmState film = requireFilm(exposure.filmId());
        UUID photoId = record.photoId();
        String imageHash;
        if (record.status() == ExposureStatus.IMAGE_STORED) {
            imageHash = record.storedImageHash();
            if (imageHash == null) throw new IllegalStateException("Stored exposure has no image hash");
        } else {
            PhotographRepository.StoredPhoto stored = store.persist(photoId, image, film.type());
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
        requireHeld(pending.cameraId(), actor, ItemKind.CAMERA);
        FilmState film = requireFilm(pending.filmId());
        requireContained(pending.cameraId(), pending.filmId(), 1,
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
            requireHeld(pending.cameraId(), prepared.photographer(), ItemKind.CAMERA);
            requireContained(pending.cameraId(), pending.filmId(), 1,
                prepared.filmType() == FilmState.Type.BLACK_AND_WHITE ? ItemKind.FILM_BW : ItemKind.FILM_COLOR);
            if (items.require(pending.cameraId()).revision() != prepared.cameraRevision()
                    || items.require(pending.filmId()).revision() != prepared.filmRevision()
                    || requireFilm(pending.filmId()).type() != prepared.filmType()) throw new IllegalStateException("Item changed");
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

    public PhotographRepository repository() { return store; }

    public Set<UUID> takeDiscardedPhotos() {
        Set<UUID> result = Set.copyOf(discardedPhotos);
        discardedPhotos.clear();
        return result;
    }

    private UUID commitStoredExposure(UUID playerId, UUID exposureId, long tick, boolean recoveringStoredImage) {
        ExposureRecord record = exposureRecords.get(exposureId);
        PendingExposure exposure = exposures.get(exposureId);
        if (record == null || exposure == null || record.status() != ExposureStatus.IMAGE_STORED
                || !record.photographer().equals(playerId)) {
            throw new IllegalStateException("Stored exposure is no longer active");
        }
        FilmState film = requireFilm(exposure.filmId());
        PreparedExposure prepared = storedReservations.get(exposureId);
        if (prepared != null) {
            try {
                requireHeld(exposure.cameraId(), playerId, ItemKind.CAMERA);
                requireContained(exposure.cameraId(), exposure.filmId(), 1,
                    prepared.filmType() == FilmState.Type.BLACK_AND_WHITE ? ItemKind.FILM_BW : ItemKind.FILM_COLOR);
                if (items.require(exposure.cameraId()).revision() != prepared.cameraRevision()
                        || items.require(exposure.filmId()).revision() != prepared.filmRevision()
                        || film.type() != prepared.filmType()) throw new IllegalStateException("Exposure items changed");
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
        CaptureMetadata metadata = captureMetadata.getOrDefault(exposureId, CaptureMetadata.EMPTY);
        PhotoRecord photo = new PhotoRecord(photoId, matchId, exposure.playerId(), exposure.requestTick(),
            film.type(), exposure.cameraId(), exposure.lensId(), exposure.focalLengthMm(), imageHash, false,
            metadata.dimension(), metadata.x(), metadata.y(), metadata.z(), metadata.yaw(), metadata.pitch(),
            metadata.phase(), metadata.targetEntityId());
        UUID cassetteId = record.cassetteId();
        FilmState consumed = film.consumeExposure();
        var itemMutations = new java.util.ArrayList<net.methanium.veiled.game.item.ItemMutation>(2);
        MatchItem filmItem = items.require(film.filmId());
        if (consumed.remainingExposures() == 0) {
            itemMutations.add(new net.methanium.veiled.game.item.ItemMutation.Move(filmItem.id(),
                new ItemLocation.Consumed(), filmItem.revision()));
        } else {
            itemMutations.add(new net.methanium.veiled.game.item.ItemMutation.SetUses(filmItem.id(),
                consumed.remainingExposures()));
        }
        ExposureRecord committedRecord = new ExposureRecord(record.exposureId(), record.photographer(),
            record.cameraId(), record.filmId(), record.photoId(), record.cassetteId(), ExposureStatus.COMMITTED,
            imageHash);
        items.applyAndCreate(itemMutations, java.util.List.of(new net.methanium.veiled.game.item.ItemCreation(
            cassetteId, ItemKind.CASSETTE,
            new ItemLocation.Delivery(exposure.playerId(),
                new net.methanium.veiled.game.item.DeliveryTarget.AtPlayer(exposure.playerId())), 0)), tick, () -> {
                    films.put(film.filmId(), consumed);
                    photos.put(photoId, photo);
                    photoByExposure.put(exposureId, photoId);
                    cassetteByExposure.put(exposureId, cassetteId);
                    cassettePhotos.put(cassetteId, photoId);
                    completed.put(exposureId, cassetteId);
                     exposureRecords.put(exposureId, committedRecord);
                     exposures.remove(exposureId);
                     captureMetadata.remove(exposureId);
                     recoveryAttemptedAt.remove(exposureId);
                     storedReservations.remove(exposureId);
                     pendingByCamera.remove(exposure.cameraId());
                 });
        if (recoveringStoredImage) {
            exposureCompletions.put(exposureId,
                new ExposureCompletion(playerId, exposureId, cassetteId));
        }
        developIfEligible(cassetteId, tick);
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
        retryPendingDevelopments(tick);
        exposures.values().stream()
            .filter(exposure -> exposureRecords.get(exposure.exposureId()).status() == ExposureStatus.IMAGE_STORED)
            .filter(exposure -> tick - exposure.requestTick() >= EXPOSURE_TIMEOUT_TICKS)
            .filter(exposure -> tick - recoveryAttemptedAt.getOrDefault(exposure.exposureId(), tick - 20) >= 20)
            .toList().forEach(exposure -> {
                recoveryAttemptedAt.put(exposure.exposureId(), tick);
                try {
                    commitStoredExposure(exposure.playerId(), exposure.exposureId(), tick, true);
                } catch (RuntimeException failedRecovery) {
                    System.getLogger(PhotographyService.class.getName()).log(System.Logger.Level.ERROR,
                        "Photograph recovery failed for match " + matchId + ", camera " + exposure.cameraId()
                            + ", exposure " + exposure.exposureId(), failedRecovery);
                }
            });
        exposures.values().stream().filter(exposure -> exposureRecords.get(exposure.exposureId()).status() == ExposureStatus.RESERVED)
            .filter(exposure -> tick - exposure.requestTick() >= EXPOSURE_TIMEOUT_TICKS)
            .map(PendingExposure::exposureId).toList().forEach(this::removeExposure);
    }

    public void commitStoredExposures(long tick) {
        exposures.values().stream()
            .filter(exposure -> exposureRecords.get(exposure.exposureId()).status() == ExposureStatus.IMAGE_STORED)
            .filter(exposure -> tick - recoveryAttemptedAt.getOrDefault(exposure.exposureId(), tick - 20) >= 20)
            .toList().forEach(exposure -> {
                recoveryAttemptedAt.put(exposure.exposureId(), tick);
                try {
                    commitStoredExposure(exposure.playerId(), exposure.exposureId(), tick, true);
                } catch (RuntimeException failure) {
                    System.getLogger(PhotographyService.class.getName()).log(System.Logger.Level.ERROR,
                        "Stored photograph commit failed for " + exposure.exposureId(), failure);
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

    public FilmState filmState(UUID filmId) { return requireFilm(filmId); }
    public double focalLengthMm(UUID cameraId) { return requireCamera(cameraId).focalLengthMm(); }

    public void onNightStarted(long tick) {
        lastDevelopmentCutoffTick = Math.max(lastDevelopmentCutoffTick, tick);
        developEligiblePhotographs(tick);
    }

    public void developEligiblePhotographs(long tick) {
        if (lastDevelopmentCutoffTick == Long.MIN_VALUE) return;
        for (UUID cassetteId : List.copyOf(cassettePhotos.keySet())) {
            UUID photoId = cassettePhotos.get(cassetteId);
            PhotoRecord photo = photos.get(photoId);
            if (photo == null) {
                reportMissingPhotograph(cassetteId, photoId);
                continue;
            }
            if (photo.captureTick() <= lastDevelopmentCutoffTick) {
                tryDevelop(cassetteId, photo, tick);
            }
        }
    }

    private void developIfEligible(UUID cassetteId, long tick) {
        UUID photoId = cassettePhotos.get(cassetteId);
        PhotoRecord photo = photos.get(photoId);
        if (photo != null && photo.captureTick() <= lastDevelopmentCutoffTick) {
            tryDevelop(cassetteId, photo, tick);
        }
    }

    private void tryDevelop(UUID cassetteId, PhotoRecord photo, long tick) {
        try {
            developCassette(cassetteId, photo, tick);
        } catch (RuntimeException failure) {
            pendingDevelopmentRetries.add(cassetteId);
            developmentRetryAttemptedAt.put(cassetteId, tick);
            String reason = failure.getClass().getName() + ": " + failure.getMessage();
            if (!reason.equals(developmentFailureReasons.put(cassetteId, reason))) {
                System.getLogger(PhotographyService.class.getName()).log(System.Logger.Level.ERROR,
                    "Could not develop cassette " + cassetteId + " for photograph " + photo.photoId(), failure);
            }
        }
    }

    private void developCassette(UUID cassetteId, PhotoRecord photo, long tick) {
        MatchItem cassette = items.require(cassetteId);
        if (cassette.kind() != ItemKind.CASSETTE && cassette.kind() != ItemKind.PHOTOGRAPH) {
            throw new IllegalStateException("Undeveloped photograph has invalid item kind "
                + cassette.kind() + " for cassette " + cassetteId + " and photo " + photo.photoId());
        }
        boolean changeKind = cassette.kind() == ItemKind.CASSETTE;
        boolean updateRecord = !photo.developed();
        if (!changeKind && !updateRecord) {
            completeDevelopmentRetry(cassetteId);
            return;
        }
        PhotoRecord developed = new PhotoRecord(photo.photoId(), photo.matchId(), photo.photographer(),
            photo.captureTick(), photo.filmType(), photo.cameraId(), photo.lensId(), photo.focalLengthMm(),
            photo.contentHash(), true, photo.dimension(), photo.x(), photo.y(), photo.z(), photo.yaw(), photo.pitch(),
            photo.phase(), photo.targetEntityId());
        List<net.methanium.veiled.game.item.ItemMutation> mutations = changeKind
            ? List.of(new net.methanium.veiled.game.item.ItemMutation.ChangeKind(cassetteId, ItemKind.PHOTOGRAPH))
            : List.of();
        items.applyAndCreate(mutations, List.of(), tick, () -> {
            if (updateRecord) photos.put(photo.photoId(), developed);
        });
        changedPhotographItems.add(cassetteId);
        completeDevelopmentRetry(cassetteId);
    }

    private void completeDevelopmentRetry(UUID cassetteId) {
        pendingDevelopmentRetries.remove(cassetteId);
        developmentRetryAttemptedAt.remove(cassetteId);
        developmentFailureReasons.remove(cassetteId);
    }

    private void reportMissingPhotograph(UUID cassetteId, UUID photoId) {
        String reason = "missing photograph " + photoId;
        if (!reason.equals(developmentFailureReasons.put(cassetteId, reason))) {
            System.getLogger(PhotographyService.class.getName()).log(System.Logger.Level.ERROR,
                "Cassette {0} refers to missing photograph {1}", cassetteId, photoId);
        }
    }

    private void retryPendingDevelopments(long tick) {
        for (UUID cassetteId : List.copyOf(pendingDevelopmentRetries)) {
            if (tick - developmentRetryAttemptedAt.getOrDefault(cassetteId, tick - 20) < 20) continue;
            developmentRetryAttemptedAt.put(cassetteId, tick);
            UUID photoId = cassettePhotos.get(cassetteId);
            PhotoRecord photo = photos.get(photoId);
            if (photo == null) {
                pendingDevelopmentRetries.remove(cassetteId);
                continue;
            }
            tryDevelop(cassetteId, photo, tick);
        }
    }

    public Set<UUID> changedPhotographItems() { return Set.copyOf(changedPhotographItems); }

    public void acknowledgeChangedPhotographItems(Set<UUID> itemIds) {
        changedPhotographItems.removeAll(itemIds);
    }

    public Map<UUID, ExposureCompletion> pendingExposureCompletions() {
        return Map.copyOf(exposureCompletions);
    }

    public void acknowledgeExposureCompletions(Set<UUID> exposureIds) {
        exposureCompletions.keySet().removeAll(exposureIds);
    }

    public byte[] readDevelopedPhoto(UUID player, UUID photographItemId) throws IOException {
        PhotoRecord photo = developedPhoto(player, photographItemId);
        UUID photoId = photo.photoId();
        return store.read(photoId);
    }

    public PhotoRecord developedPhoto(UUID player, UUID photographItemId) {
        var item = items.require(photographItemId);
        if (item.kind() != ItemKind.PHOTOGRAPH || !items.controls(player, photographItemId)) {
            throw new IllegalArgumentException("Photograph is not controlled by this player");
        }
        UUID photoId = cassettePhotos.get(photographItemId);
        PhotoRecord photo = photos.get(photoId);
        if (photo == null || !photo.developed()) throw new IllegalStateException("Photograph is missing or undeveloped");
        return photo;
    }

    public void cleanup() throws IOException {
        cancelAllExposures();
        exposureRecords.clear();
        photoByExposure.clear();
        cassetteByExposure.clear();
        completed.clear();
        store.deleteAll();
    }

    public PhotographRepository detachCleanup() {
        cancelAllExposures();
        store.detach();
        exposureRecords.clear();
        photoByExposure.clear();
        cassetteByExposure.clear();
        completed.clear();
        return store;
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

    private CameraState requireCamera(UUID cameraId) {
        CameraState camera = cameras.get(cameraId);
        if (camera == null) throw new IllegalArgumentException("Unknown camera");
        return camera;
    }

    private LensState requireLens(UUID lensId) {
        LensState lens = lenses.get(lensId);
        if (lens == null) throw new IllegalStateException("Camera has no lens");
        return lens;
    }

    private LensState requireRegisteredLens(UUID lensId) {
        LensState lens = lenses.get(lensId);
        if (lens == null) throw new IllegalStateException("Lens was not initialized");
        return lens;
    }

    private FilmState requireFilm(UUID filmId) {
        FilmState film = films.get(filmId);
        if (film == null) throw new IllegalStateException("Camera has no film");
        return film;
    }

    private void requireContained(UUID cameraId, UUID itemId, int slot, ItemKind kind) {
        var item = items.require(itemId);
        if (item.kind() != kind || !item.location().equals(new ItemLocation.Contained(cameraId, slot))) {
            throw new IllegalArgumentException("Camera attachment is invalid");
        }
    }

    private UUID requireAttachment(UUID cameraId, int slot, ItemKind kind) {
        UUID itemId = items.containers().itemAt(items, cameraId, slot);
        if (itemId == null || kind != null && items.require(itemId).kind() != kind) {
            throw new IllegalStateException("Camera attachment is missing or invalid");
        }
        return itemId;
    }

    private void requireHeld(UUID itemId, UUID player, ItemKind kind) {
        var item = items.require(itemId);
        if (item.kind() != kind || !(item.location() instanceof ItemLocation.Held held)
                || !held.playerId().equals(player)) throw new IllegalArgumentException("Item is not held");
    }

    private record CaptureMetadata(String dimension, double x, double y, double z,
            float yaw, float pitch, String phase, UUID targetEntityId) {
        private static final CaptureMetadata EMPTY = new CaptureMetadata("", 0, 0, 0, 0, 0, "", null);
    }
}
