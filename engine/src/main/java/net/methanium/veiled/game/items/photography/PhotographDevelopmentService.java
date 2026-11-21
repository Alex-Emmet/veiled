package net.methanium.veiled.game.items.photography;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import net.methanium.veiled.game.items.item.model.MatchItem;

final class PhotographDevelopmentService {
    private final ItemService items;
    private final PhotographRepository store;
    private final Map<UUID, PhotoRecord> photos = new HashMap<>();
    private final Map<UUID, UUID> cassettePhotos = new HashMap<>();
    private long lastDevelopmentCutoffTick = Long.MIN_VALUE;
    private final Set<UUID> changedPhotographItems = new HashSet<>();
    private final Set<UUID> pendingDevelopmentRetries = new HashSet<>();
    private final Map<UUID, Long> developmentRetryAttemptedAt = new HashMap<>();
    private final Map<UUID, String> developmentFailureReasons = new HashMap<>();

    PhotographDevelopmentService(ItemService items, PhotographRepository store) {
        this.items = items;
        this.store = store;
    }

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

    void developIfEligible(UUID cassetteId, long tick) {
        UUID photoId = cassettePhotos.get(cassetteId);
        PhotoRecord photo = photos.get(photoId);
        if (photo != null && photo.captureTick() <= lastDevelopmentCutoffTick) {
            tryDevelop(cassetteId, photo, tick);
        }
    }

    private void tryDevelop(UUID cassetteId, PhotoRecord photo, long tick) {
        try {
            developCassette(cassetteId, photo, tick);
        } catch (ItemCommitFailureException fatal) {
            throw fatal;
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
        ItemTransaction transaction = items.beginTransaction();
        if (changeKind) transaction.changeKind(cassetteId, ItemKind.PHOTOGRAPH);
        items.commit(transaction, tick, new PreparedItemCompanion() {
            @Override public void validateCurrent() {
                if (photos.get(photo.photoId()) != photo || !photo.photoId().equals(cassettePhotos.get(cassetteId))) {
                    throw new IllegalStateException("Photograph changed before development");
                }
            }

            @Override public void applyPrepared() {
                if (updateRecord) photos.put(photo.photoId(), developed);
            }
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

    void retryPendingDevelopments(long tick) {
        for (UUID cassetteId : List.copyOf(pendingDevelopmentRetries)) {
            if (tick - developmentRetryAttemptedAt.getOrDefault(cassetteId, tick - 20) < 20) continue;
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

    PreparedItemCompanion prepareCapturedPhoto(PhotoRecord photo, UUID cassetteId) {
        return new PreparedItemCompanion() {
            @Override public void validateCurrent() {
                if (photos.containsKey(photo.photoId()) || cassettePhotos.containsKey(cassetteId)) {
                    throw new IllegalStateException("Exposure was already registered");
                }
            }

            @Override public void applyPrepared() {
                photos.put(photo.photoId(), photo);
                cassettePhotos.put(cassetteId, photo.photoId());
            }
        };
    }
}
