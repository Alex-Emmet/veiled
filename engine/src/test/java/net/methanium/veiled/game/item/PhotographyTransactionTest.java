package net.methanium.veiled.game.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import net.methanium.veiled.game.items.item.ItemApplicationService;
import net.methanium.veiled.game.items.item.model.ItemMutation;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.game.items.item.transaction.ItemCommitFailureException;
import net.methanium.veiled.game.items.item.transaction.ItemCustodyService;
import net.methanium.veiled.game.items.item.transaction.ItemRequestIds;
import net.methanium.veiled.game.items.item.transaction.PreparedItemCompanion;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import net.methanium.veiled.game.items.photography.CameraState;
import net.methanium.veiled.game.items.photography.CaptureContext;
import net.methanium.veiled.game.items.photography.CameraRejectedException;
import net.methanium.veiled.game.items.photography.CameraRejectionReason;
import net.methanium.veiled.game.items.photography.ExposureStatus;
import net.methanium.veiled.game.items.photography.FilmState;
import net.methanium.veiled.game.items.photography.LensState;
import net.methanium.veiled.game.items.photography.PendingExposure;
import net.methanium.veiled.game.items.photography.PhotographRepository;
import net.methanium.veiled.game.items.photography.PhotographyService;
import net.methanium.veiled.game.items.photography.UploadPreparation;
import net.methanium.veiled.game.session.state.MatchPhase;
import org.junit.jupiter.api.Test;

class PhotographyTransactionTest {
    @Test
    void expectedRejectionsDoNotConsumeEquipment() {
        for (var reason : CameraRejectionReason.values()) checkRejection(reason);
    }

    private static void checkRejection(CameraRejectionReason reason) {
        UUID match = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        var items = new ItemService(match, new ItemCustodyService());
        var camera = items.create(ItemKind.CAMERA, new ItemLocation.Held(player, 0), 0, 1);
        var lens = items.create(ItemKind.LENS, new ItemLocation.Contained(camera.id(), 0), 0, 1);
        var film = items.create(ItemKind.FILM_COLOR, new ItemLocation.Contained(camera.id(), 1), 0, 1);
        var flash = items.create(ItemKind.FLASHBULB, new ItemLocation.Contained(camera.id(), 2), 0, 1);
        var photography = new PhotographyService(match, items, new MemoryPhotographs());
        photography.registerCamera(new CameraState(camera.id(), 35));
        photography.installLens(camera.id(), lens.id(), new LensState(28, 50));
        if (reason == CameraRejectionReason.FILM_EXHAUSTED) {
            items.apply(java.util.List.of(new net.methanium.veiled.game.items.item.model.ItemMutation.SetUses(film.id(), 0)), 2);
        }
        photography.installFilm(camera.id(), film.id(), FilmState.Type.COLOR);
        switch (reason) {
            case NO_LENS -> items.transfer(player, lens.id(), new ItemLocation.Held(player, 1), 2);
            case NO_FILM -> items.transfer(player, film.id(), new ItemLocation.Held(player, 1), 2);
            case NO_FLASH -> items.transfer(player, flash.id(), new ItemLocation.Held(player, 1), 2);
            case EXPOSURE_PENDING -> photography.beginExposure(player, camera.id(), 35, false, context(2));
            default -> { }
        }
        var filmBefore = items.require(film.id());
        var flashBefore = items.require(flash.id());
        var rejected = assertThrows(CameraRejectedException.class, () -> photography.beginExposure(player, camera.id(),
            35, true, context(3)));
        assertEquals(reason, rejected.reason());
        assertEquals(filmBefore, items.require(film.id()));
        assertEquals(flashBefore, items.require(flash.id()));
        assertEquals(filmBefore.remainingUses(), photography.filmState(film.id()).remainingExposures());
        if (reason == CameraRejectionReason.NO_LENS) {
            assertEquals(reason, assertThrows(CameraRejectedException.class,
                () -> photography.lensForCamera(camera.id())).reason());
        }
    }

    @Test
    void retryingUploadKeepsTheOriginalReservationAndExposure() {
        var fixture = equipped(ItemKind.FILM_COLOR, FilmState.Type.COLOR);
        var photography = fixture.photography();
        var exposure = photography.beginExposure(fixture.player(), fixture.camera().id(), 35, false, context(3));
        var first = (net.methanium.veiled.game.items.photography.UploadPreparation.Start)
            photography.prepareUpload(fixture.player(), exposure.exposureId(), 4);

        var retry = (net.methanium.veiled.game.items.photography.UploadPreparation.Processing)
            photography.prepareUpload(fixture.player(), exposure.exposureId(), 5);
        assertEquals(first.reservation().token(), retry.token());
        assertEquals(ExposureStatus.RESERVED, photography.exposure(exposure.exposureId()).status());
        assertEquals(20, photography.filmState(fixture.film().id()).remainingExposures());
    }

    @Test
    void filmExposureAndFolderReadingKeepPhysicalIdentityAndState() throws IOException {
        var fixture = equipped(ItemKind.FILM_COLOR, FilmState.Type.COLOR);

        var exposure = fixture.reserve(35, 3);
        UUID cassetteId = fixture.photography().finishExposure(fixture.player(), exposure.exposureId(), new byte[] {1}, 4);
        assertEquals(ExposureStatus.COMMITTED, fixture.photography().exposure(exposure.exposureId()).status());
        assertEquals(cassetteId, fixture.photography().finishExposure(fixture.player(), exposure.exposureId(), new byte[] {2}, 5));
        assertEquals(19, fixture.photography().filmState(fixture.film().id()).remainingExposures());

        fixture.items().transfer(fixture.player(), fixture.film().id(), new ItemLocation.Held(fixture.player(), 2), 6);
        fixture.items().transfer(fixture.player(), fixture.film().id(), new ItemLocation.Contained(fixture.camera().id(), 1), 7);
        fixture.photography().installFilm(fixture.camera().id(), fixture.film().id(), FilmState.Type.COLOR);
        assertEquals(19, fixture.photography().filmState(fixture.film().id()).remainingExposures());

        fixture.items().moveFromSystem(cassetteId, new ItemLocation.Held(fixture.player(), 3), 8);
        fixture.photography().onNightStarted(9);
        assertEquals(ItemKind.PHOTOGRAPH, fixture.items().require(cassetteId).kind());
        long developedRevision = fixture.items().require(cassetteId).revision();
        fixture.photography().developEligiblePhotographs(10);
        assertEquals(cassetteId, fixture.items().require(cassetteId).id());
        assertEquals(developedRevision, fixture.items().require(cassetteId).revision());
        var folder = fixture.items().create(ItemKind.DOCUMENT_FOLDER, new ItemLocation.Held(fixture.player(), 4), 0, 9);
        fixture.items().transfer(fixture.player(), cassetteId, new ItemLocation.Contained(folder.id(), 0), 10);
        assertArrayEquals(new byte[] {1}, fixture.photography().readDevelopedPhoto(fixture.player(), cassetteId));
    }

    @Test
    void exposureUploadedAfterNightStillDevelopsUsingCaptureTick() throws IOException {
        var fixture = equipped(ItemKind.FILM_COLOR, FilmState.Type.COLOR);

        var exposure = fixture.reserve(35, 3);
        fixture.photography().onNightStarted(10);
        UUID photographId = fixture.photography().finishExposure(fixture.player(), exposure.exposureId(), new byte[] {1}, 11);

        assertEquals(ItemKind.PHOTOGRAPH, fixture.items().require(photographId).kind());

        var laterExposure = fixture.reserve(35, 12);
        UUID laterCassetteId = fixture.photography().finishExposure(fixture.player(), laterExposure.exposureId(), new byte[] {2}, 13);
        assertEquals(ItemKind.CASSETTE, fixture.items().require(laterCassetteId).kind());
    }

    @Test
    void invalidImageDoesNotConsumeFilmOrCommitAnExposure() {
        var fixture = equipped(ItemKind.FILM_BW, FilmState.Type.BLACK_AND_WHITE);
        var exposure = fixture.photography().beginExposure(fixture.player(), fixture.camera().id(), 28, false,
            context(3));

        assertThrows(IllegalArgumentException.class,
            () -> fixture.photography().finishExposure(fixture.player(), exposure.exposureId(), new byte[0], 4));
        assertEquals(20, fixture.photography().filmState(fixture.film().id()).remainingExposures());
        assertEquals(ExposureStatus.RESERVED, fixture.photography().exposure(exposure.exposureId()).status());
    }

    @Test
    void rejectedLensSwapLeavesFocalLengthAndAttachmentsUnchanged() {
        var fixture = equipped(ItemKind.FILM_COLOR, FilmState.Type.COLOR);
        var camera = fixture.camera();
        var items = fixture.items();
        var photography = fixture.photography();
        var lensSlot = new ItemLocation.Contained(camera.id(), 0);
        var oldLens = items.require(items.occupant(lensSlot));
        var replacement = items.create(ItemKind.LENS, new ItemLocation.Held(fixture.player(), 3), 0, 3);
        photography.registerLens(replacement.id(), 50, 100);
        var insert = new ItemMutation.Move(replacement.id(), lensSlot, replacement.revision());

        assertThrows(IllegalStateException.class,
            () -> photography.applyAttachmentTransaction(camera.id(), 0, replacement.id(), List.of(insert), 4));
        assertEquals(28, photography.focalLengthMm(camera.id()));
        assertEquals(oldLens.id(), items.occupant(lensSlot));
        assertEquals(replacement, items.require(replacement.id()));

        photography.applyAttachmentTransaction(camera.id(), 0, replacement.id(), List.of(insert,
            new ItemMutation.Move(oldLens.id(), replacement.location(), oldLens.revision())), 5);
        assertEquals(50, photography.focalLengthMm(camera.id()));
        assertEquals(replacement.id(), items.occupant(lensSlot));
        assertEquals(oldLens.id(), items.occupant(replacement.location()));
    }

    @Test
    void cassetteIdentityConflictLeavesStoredImageAndFilmUnchanged() {
        var fixture = equipped(ItemKind.FILM_BW, FilmState.Type.BLACK_AND_WHITE);
        var photography = fixture.photography();
        var exposure = photography.beginExposure(fixture.player(), fixture.camera().id(), 28, false, context(3));
        var reserved = photography.exposure(exposure.exposureId());
        var incumbent = fixture.items().create(reserved.cassetteId(), ItemKind.CASSETTE, new ItemLocation.Consumed(), 0, 3);

        assertThrows(IllegalStateException.class,
            () -> photography.finishExposure(fixture.player(), exposure.exposureId(), new byte[] {1}, 4));

        var stored = photography.exposure(exposure.exposureId());
        assertEquals(ExposureStatus.IMAGE_STORED, stored.status());
        assertEquals(reserved.photoId(), stored.photoId());
        assertEquals(20, photography.filmState(fixture.film().id()).remainingExposures());
        assertEquals(fixture.film().id(), fixture.items().occupant(new ItemLocation.Contained(fixture.camera().id(), 1)));
        assertEquals(incumbent, fixture.items().require(stored.cassetteId()));
        assertEquals(Set.of(), fixture.items().pendingDeliveries());
    }

    @Test
    void faultedItemStoreStopsExposureRecoveryAndDevelopment() throws IOException {
        var fixture = equipped(ItemKind.FILM_BW, FilmState.Type.BLACK_AND_WHITE);
        var photography = fixture.photography();
        var first = photography.beginExposure(fixture.player(), fixture.camera().id(), 28, false, context(3));
        UUID cassette = photography.finishExposure(fixture.player(), first.exposureId(), new byte[] {1}, 4);
        var second = photography.beginExposure(fixture.player(), fixture.camera().id(), 28, false, context(5));
        var upload = (UploadPreparation.Start) photography.prepareUpload(fixture.player(), second.exposureId(), 6);
        var stored = new PhotographRepository.StoredPhoto("image", 1);
        var attachment = fixture.items().require(fixture.film().id());
        photography.acceptStoredImage(upload.reservation(), stored, 7);
        var failure = new IllegalStateException("unexpected apply failure");
        assertThrows(ItemCommitFailureException.class, () -> fixture.items().commit(fixture.items().beginTransaction(),
            8, new PreparedItemCompanion() {
                @Override public void validateCurrent() {}
                @Override public void applyPrepared() { throw failure; }
            }));

        assertSame(failure, assertThrows(ItemCommitFailureException.class, () -> photography.commitStoredExposures(9)).getCause());
        assertSame(failure, assertThrows(ItemCommitFailureException.class, () -> photography.commitStoredExposures(10)).getCause());
        assertSame(failure, assertThrows(ItemCommitFailureException.class, () -> photography.onNightStarted(11)).getCause());
        assertEquals(ExposureStatus.IMAGE_STORED, photography.exposure(second.exposureId()).status());
        assertEquals(attachment, fixture.items().snapshot().get(attachment.id()));
        assertEquals(ItemKind.CASSETTE, fixture.items().snapshot().get(cassette).kind());
        assertEquals(Set.of(), photography.changedPhotographItems());
    }

    @Test
    void captureReplayUsesOriginalContextThroughStoredImageRecovery() {
        var fixture = equipped(ItemKind.FILM_COLOR, FilmState.Type.COLOR);
        var requests = fixture.requests();
        var requestId = ItemRequestIds.create();
        var actor = fixture.player();
        var cameraId = fixture.camera().id();
        var flash = fixture.items().create(ItemKind.FLASHBULB, new ItemLocation.Contained(cameraId, 2), 0, 3);
        var original = new CaptureContext(8, MatchPhase.FREE_DAY, "minecraft:overworld",
            1.25, 74, -3.5, 151, -8, UUID.randomUUID());
        var pose = new AtomicReference<>(original);
        var samples = new AtomicInteger();
        Supplier<CaptureContext> fresh = () -> {
            samples.incrementAndGet();
            return pose.get();
        };
        var exposure = requests.beginExposure(actor, requestId, cameraId, 35, true, fresh);

        pose.set(new CaptureContext(9, original.phase(), original.dimension(), 5, 76, 19, 40, 4, null));
        assertSame(exposure, requests.beginExposure(actor, requestId, cameraId, 35, true, fresh));
        pose.set(new CaptureContext(20, MatchPhase.NIGHT_SELECTION, "minecraft:the_nether", 0, 60, 0, 0, 0, null));
        assertSame(exposure, requests.beginExposure(actor, requestId, cameraId, 35, true, fresh));
        assertSame(original, exposure.context());
        assertEquals(1, samples.get());

        var upload = (UploadPreparation.Start) requests.prepareUpload(actor, exposure.exposureId(), 21);
        var photography = fixture.photography();
        photography.acceptStoredImage(upload.reservation(), new PhotographRepository.StoredPhoto("image", 1), 22);
        assertSame(exposure, requests.beginExposure(actor, requestId, cameraId, 35, true, fresh));
        assertEquals(ExposureStatus.IMAGE_STORED, photography.exposure(exposure.exposureId()).status());

        photography.commitStoredExposures(23);
        var committed = photography.exposure(exposure.exposureId());
        var flashAfterCommit = fixture.items().require(flash.id());
        assertEquals(ExposureStatus.COMMITTED, committed.status());
        assertSame(exposure, requests.beginExposure(actor, requestId, cameraId, 35, true, fresh));
        assertEquals(committed.cassetteId(), requests.commitStoredExposure(actor, exposure.exposureId(), 24));
        photography.commitStoredExposures(25);
        assertEquals(1, samples.get());
        assertEquals(19, photography.filmState(fixture.film().id()).remainingExposures());
        assertEquals(flashAfterCommit, fixture.items().require(flash.id()));
        assertEquals(Set.of(committed.cassetteId()), fixture.items().pendingDeliveries());

        fixture.items().moveFromSystem(committed.cassetteId(), new ItemLocation.Held(actor, 3), 26);
        photography.onNightStarted(27);
        var photo = photography.developedPhoto(actor, committed.cassetteId());
        assertEquals(original, new CaptureContext(photo.captureTick(), MatchPhase.valueOf(photo.phase()),
            photo.dimension(), photo.x(), photo.y(), photo.z(), photo.yaw(), photo.pitch(), photo.targetEntityId()));
    }

    @Test
    void conflictingCaptureIntentDoesNotSampleFreshContextOrUseEquipment() {
        var fixture = equipped(ItemKind.FILM_COLOR, FilmState.Type.COLOR);
        var request = fixture.captureRequest();
        var flash = fixture.items().create(ItemKind.FLASHBULB, new ItemLocation.Contained(request.camera(), 2), 0, 2);
        var reserved = request.begin(90, false, () -> context(3));
        var cameraBefore = fixture.items().require(request.camera());
        var filmBefore = fixture.items().require(fixture.film().id());
        Supplier<CaptureContext> unexpected = () -> {
            throw new AssertionError("A conflicting request sampled context");
        };

        assertThrows(IllegalArgumentException.class,
            () -> request.service().beginExposure(request.actor(), request.id(), UUID.randomUUID(), 90, false, unexpected));
        assertThrows(IllegalArgumentException.class,
            () -> request.begin(91, false, unexpected));
        assertThrows(IllegalArgumentException.class,
            () -> request.begin(90, true, unexpected));
        assertEquals(50, fixture.photography().focalLengthMm(request.camera()));
        assertEquals(cameraBefore, fixture.items().require(request.camera()));
        assertEquals(filmBefore, fixture.items().require(filmBefore.id()));
        assertEquals(flash, fixture.items().require(flash.id()));
        assertEquals(ExposureStatus.RESERVED, fixture.photography().exposure(reserved.exposureId()).status());
    }

    @Test
    void cancelledCaptureReplayDoesNotReserveAnotherExposure() {
        var fixture = equipped(ItemKind.FILM_COLOR, FilmState.Type.COLOR);
        var request = fixture.captureRequest();
        var exposure = request.begin(35, false, () -> context(3));
        assertSame(exposure, request.service().cancelExposureRequest(request.actor(), request.id()));

        assertSame(exposure, request.begin(35, false, () -> {
            throw new AssertionError("A canceled request sampled context");
        }));
        assertEquals(20, fixture.photography().filmState(fixture.film().id()).remainingExposures());
        assertEquals(ExposureStatus.CANCELLED, fixture.photography().exposure(exposure.exposureId()).status());
        var fresh = request.service().beginExposure(request.actor(), ItemRequestIds.create(), request.camera(), 35, false, () -> context(4));
        assertNotEquals(exposure.exposureId(), fresh.exposureId());
    }

    @Test
    void captureContextFailureLeavesTheCommandFreshForRetry() {
        var fixture = equipped(ItemKind.FILM_COLOR, FilmState.Type.COLOR);
        var request = fixture.captureRequest();
        var failure = new IllegalStateException("Capture pose unavailable");
        assertSame(failure, assertThrows(IllegalStateException.class, () ->
            request.begin(35, false, () -> { throw failure; })));
        assertNull(request.service().cancelExposureRequest(request.actor(), request.id()));
        assertEquals(28, fixture.photography().focalLengthMm(request.camera()));

        var context = context(5);
        var exposure = request.begin(35, false, () -> context);
        assertSame(context, exposure.context());
        assertEquals(ExposureStatus.RESERVED, fixture.photography().exposure(exposure.exposureId()).status());
    }

    @Test
    void cancelledCaptureRecordsFollowTheReplayWindow() {
        var fixture = equipped(ItemKind.FILM_COLOR, FilmState.Type.COLOR);
        var operations = fixture.requests();
        long boundary = ItemRequestIds.nowMillis();
        var previousWindow = new ArrayList<UUID>();
        for (int window = 0; window < 5; window++) {
            operations.expireCaptureRequests(boundary);
            for (UUID expired : previousWindow) {
                assertThrows(IllegalArgumentException.class, () -> fixture.photography().exposure(expired));
            }
            previousWindow.clear();
            for (int index = 0; index < 12; index++) {
                var request = ItemRequestIds.createAt(boundary);
                var pending = operations.beginExposure(fixture.player(), request, fixture.camera().id(), 35, false, () -> context(3));
                operations.cancelExposureRequest(fixture.player(), request);
                previousWindow.add(pending.exposureId());
            }
            boundary += 120_000;
            operations.expireCaptureRequests(boundary - 1);
            for (UUID retained : previousWindow) {
                assertEquals(ExposureStatus.CANCELLED, fixture.photography().exposure(retained).status());
            }
        }
        assertEquals(20, fixture.photography().filmState(fixture.film().id()).remainingExposures());
    }

    @Test
    void cancelledUploadKeepsTheRecordUntilTheAdmittedWriteSettles() {
        var fixture = equipped(ItemKind.FILM_COLOR, FilmState.Type.COLOR);
        var operations = fixture.requests();
        long issuedAt = ItemRequestIds.nowMillis();
        var pending = beginTimedCapture(fixture, operations, issuedAt);
        UUID actor = fixture.player();
        UUID exposureId = pending.exposureId();
        var upload = (UploadPreparation.Start) operations.prepareUpload(actor, exposureId, 4);
        operations.expireCaptureRequests(issuedAt + 120_000);
        var photography = fixture.photography();
        assertEquals(ExposureStatus.RESERVED, photography.exposure(exposureId).status());

        operations.cancelExposure(actor, exposureId);
        assertEquals(ExposureStatus.CANCELLED, photography.exposure(exposureId).status());
        assertFalse(photography.acceptStoredImage(upload.reservation(), new PhotographRepository.StoredPhoto("cancelled", 1), 5));
        assertThrows(IllegalArgumentException.class, () -> photography.exposure(exposureId));
        assertEquals(20, photography.filmState(fixture.film().id()).remainingExposures());
    }

    @Test
    void storedExposureRemainsRecoverableAfterCaptureRequestRetirement() {
        var fixture = equipped(ItemKind.FILM_COLOR, FilmState.Type.COLOR);
        var operations = fixture.requests();
        var photography = fixture.photography();
        long issuedAt = ItemRequestIds.nowMillis();
        UUID exposureId = beginTimedCapture(fixture, operations, issuedAt).exposureId();
        var upload = (UploadPreparation.Start) operations.prepareUpload(fixture.player(), exposureId, 4);
        assertTrue(photography.acceptStoredImage(upload.reservation(), new PhotographRepository.StoredPhoto("stored", 1), 5));
        operations.expireCaptureRequests(issuedAt + 120_000);
        assertEquals(ExposureStatus.IMAGE_STORED, photography.exposure(exposureId).status());

        UUID cassette = operations.commitStoredExposure(fixture.player(), exposureId, 6);
        operations.close();
        assertEquals(ExposureStatus.COMMITTED, photography.exposure(exposureId).status());
        assertEquals(cassette, photography.exposure(exposureId).cassetteId());
        assertEquals(19, photography.filmState(fixture.film().id()).remainingExposures());
    }

    @Test
    void directCancellationReclaimsImmediatelyAndUntimedRequestsRetainUntilClose() {
        var fixture = equipped(ItemKind.FILM_COLOR, FilmState.Type.COLOR);
        var photography = fixture.photography();
        var direct = fixture.reserve(35, 3);
        photography.cancelExposure(fixture.player(), direct.exposureId());
        assertThrows(IllegalArgumentException.class, () -> photography.exposure(direct.exposureId()));

        var operations = fixture.requests();
        var untimed = UUID.randomUUID();
        var reserved = operations.beginExposure(fixture.player(), untimed, fixture.camera().id(), 35, false, () -> context(4));
        operations.cancelExposureRequest(fixture.player(), untimed);
        operations.expireCaptureRequests(ItemRequestIds.nowMillis() + 240_000);
        assertEquals(ExposureStatus.CANCELLED, photography.exposure(reserved.exposureId()).status());
        operations.close();
        assertThrows(IllegalArgumentException.class, () -> photography.exposure(reserved.exposureId()));
    }

    private static PendingExposure beginTimedCapture(Equipped fixture, ItemApplicationService operations, long issuedAt) {
        return operations.beginExposure(fixture.player(), ItemRequestIds.createAt(issuedAt), fixture.camera().id(),
            35, false, () -> context(3));
    }

    private static CaptureContext context(long tick) {
        return new CaptureContext(tick, MatchPhase.FREE_DAY, "minecraft:overworld", 1, 2, 3, 0, 0, null);
    }

    private record Equipped(UUID player, ItemService items, MatchItem camera, MatchItem film, PhotographyService photography) {
        PendingExposure reserve(double focalLength, long tick) {
            return photography.beginExposure(player, camera.id(), focalLength, false, context(tick));
        }

        ItemApplicationService requests() {
            return new ItemApplicationService(items, photography, null, null, null, null, null);
        }

        CaptureRequest captureRequest() {
            return new CaptureRequest(requests(), ItemRequestIds.create(), player, camera.id());
        }
    }

    private record CaptureRequest(ItemApplicationService service, UUID id, UUID actor, UUID camera) {
        PendingExposure begin(double focalLength, boolean flash, Supplier<CaptureContext> context) {
            return service.beginExposure(actor, id, camera, focalLength, flash, context);
        }
    }

    private static Equipped equipped(ItemKind filmKind, FilmState.Type filmType) {
        var match = UUID.randomUUID();
        var alice = UUID.randomUUID();
        var items = new ItemService(match, new ItemCustodyService());
        var camera = items.create(ItemKind.CAMERA, new ItemLocation.Held(alice, 0), 0, 1);
        var lens = items.create(ItemKind.LENS, new ItemLocation.Held(alice, 1), 0, 1);
        var film = items.create(filmKind, new ItemLocation.Held(alice, 2), 0, 1);
        var photography = new PhotographyService(match, items, new MemoryPhotographs());
        photography.registerCamera(new CameraState(camera.id(), 28));
        items.transfer(alice, lens.id(), new ItemLocation.Contained(camera.id(), 0), 2);
        photography.installLens(camera.id(), lens.id(), new LensState(28, 50));
        items.transfer(alice, film.id(), new ItemLocation.Contained(camera.id(), 1), 2);
        photography.installFilm(camera.id(), film.id(), filmType);
        return new Equipped(alice, items, camera, film, photography);
    }

    private static final class MemoryPhotographs implements PhotographRepository {
        private final Map<UUID, byte[]> photos = new HashMap<>();

        @Override public StoredPhoto persist(UUID photoId, byte[] submitted, FilmState.Type filmType) {
            if (submitted.length == 0) throw new IllegalArgumentException("Empty image");
            photos.putIfAbsent(photoId, submitted.clone());
            return new StoredPhoto(Integer.toHexString(java.util.Arrays.hashCode(photos.get(photoId))),
                photos.get(photoId).length);
        }

        @Override public byte[] read(UUID photoId) throws IOException {
            byte[] photo = photos.get(photoId);
            if (photo == null) throw new IOException("Missing photo");
            return photo.clone();
        }

        @Override public void deleteAll() { photos.clear(); }
    }
}
