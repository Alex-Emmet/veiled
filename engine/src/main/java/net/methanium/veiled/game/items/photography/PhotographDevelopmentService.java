package net.methanium.veiled.game.items.photography;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Comparator;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.session.random.TickMath;

final class PhotographDevelopmentService {
    private final ItemService items;
    private final PhotographRepository store;
    private final Map<UUID, PhotoRecord> photos = new HashMap<>();
    private final Map<UUID, UUID> cassettePhotos = new HashMap<>();
    private record Development(UUID cassette, long dueTick) {}
    private static final Comparator<Development> DEVELOPMENT_ORDER = Comparator.comparingLong(Development::dueTick)
        .thenComparing(Development::cassette);
    private final NavigableSet<Development> undeveloped = new TreeSet<>(DEVELOPMENT_ORDER);
    private final NavigableSet<Development> pendingRetries = new TreeSet<>(DEVELOPMENT_ORDER);
    private final Map<UUID, Development> retriesByCassette = new HashMap<>();
    private long lastDevelopmentCutoffTick = Long.MIN_VALUE;
    private final Set<UUID> changedPhotographItems = new HashSet<>();
    private final Map<UUID, String> developmentFailureReasons = new HashMap<>();

    PhotographDevelopmentService(ItemService items, PhotographRepository store) {
        this.items = items;
        this.store = store;
    }

    void openDevelopmentWindow(long tick) {
        lastDevelopmentCutoffTick = Math.max(lastDevelopmentCutoffTick, tick);
    }

    void advance(long tick, ResolutionWorkBudget budget) {
        while (true) {
            var next = undeveloped.isEmpty() ? null : undeveloped.first();
            var retry = pendingRetries.isEmpty() ? null : pendingRetries.first();
            if (next != null && next.dueTick() > lastDevelopmentCutoffTick) next = null;
            if (retry != null && retry.dueTick() != Long.MAX_VALUE && retry.dueTick() <= tick
                    && (next == null || DEVELOPMENT_ORDER.compare(retry, next) < 0)) {
                next = retry;
            }
            if (next == null || !budget.trySpend()) return;
            tryDevelop(next.cassette(), photos.get(cassettePhotos.get(next.cassette())), tick);
        }
    }

    void developIfEligible(UUID cassetteId, PhotoRecord photo, long tick) {
        if (photo.captureTick() <= lastDevelopmentCutoffTick) {
            tryDevelop(cassetteId, photo, tick);
        }
    }

    private void tryDevelop(UUID cassetteId, PhotoRecord photo, long tick) {
        try {
            developCassette(cassetteId, photo, tick);
        } catch (ItemCommitFailureException fatal) {
            throw fatal;
        } catch (RuntimeException failure) {
            var retry = new Development(cassetteId, TickMath.deadline(tick, 20));
            var previous = retriesByCassette.put(cassetteId, retry);
            if (previous != null) pendingRetries.remove(previous);
            pendingRetries.add(retry);
            String reason = failure.getClass().getName() + ": " + failure.getMessage();
            if (!reason.equals(developmentFailureReasons.put(cassetteId, reason))) {
                System.getLogger(PhotographyService.class.getName()).log(System.Logger.Level.ERROR,
                    "Could not develop cassette " + cassetteId + " for photograph " + photo.photoId(), failure);
            }
        }
        undeveloped.remove(new Development(cassetteId, photo.captureTick()));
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
        var retry = retriesByCassette.remove(cassetteId);
        if (retry != null) pendingRetries.remove(retry);
        developmentFailureReasons.remove(cassetteId);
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
                undeveloped.add(new Development(cassetteId, photo.captureTick()));
            }
        };
    }
}
