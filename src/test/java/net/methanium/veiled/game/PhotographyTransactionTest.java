package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.item.ItemCustodyService;
import net.methanium.veiled.game.item.ItemKind;
import net.methanium.veiled.game.item.ItemLocation;
import net.methanium.veiled.game.item.ItemService;
import net.methanium.veiled.game.photography.CameraState;
import net.methanium.veiled.game.photography.CameraRejectedException;
import net.methanium.veiled.game.photography.CameraRejectionReason;
import net.methanium.veiled.game.photography.ExposureStatus;
import net.methanium.veiled.game.photography.FilmState;
import net.methanium.veiled.game.photography.LensState;
import net.methanium.veiled.game.photography.PhotographRepository;
import net.methanium.veiled.game.photography.PhotographyService;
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
            items.apply(java.util.List.of(new net.methanium.veiled.game.item.ItemMutation.SetUses(film.id(), 0)), 2);
        }
        photography.installFilm(camera.id(), film.id(), FilmState.Type.COLOR);
        switch (reason) {
            case NO_LENS -> items.transfer(player, lens.id(), new ItemLocation.Held(player, 1), 2);
            case NO_FILM -> items.transfer(player, film.id(), new ItemLocation.Held(player, 1), 2);
            case NO_FLASH -> items.transfer(player, flash.id(), new ItemLocation.Held(player, 1), 2);
            case EXPOSURE_PENDING -> photography.beginExposure(player, camera.id(), 35, false, MatchPhase.FREE_DAY, 2);
            default -> { }
        }
        var filmBefore = items.require(film.id());
        var flashBefore = items.require(flash.id());
        var rejected = assertThrows(CameraRejectedException.class, () -> photography.beginExposure(player, camera.id(),
            35, true, reason == CameraRejectionReason.PHASE_UNAVAILABLE ? MatchPhase.NIGHT_SELECTION : MatchPhase.FREE_DAY, 3));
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
    void filmExposureAndFolderReadingKeepPhysicalIdentityAndState() throws IOException {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        ItemService items = new ItemService(match, new ItemCustodyService());
        var camera = items.create(ItemKind.CAMERA, new ItemLocation.Held(alice, 0), 0, 1);
        var lens = items.create(ItemKind.LENS, new ItemLocation.Held(alice, 1), 0, 1);
        var film = items.create(ItemKind.FILM_COLOR, new ItemLocation.Held(alice, 2), 0, 1);
        MemoryPhotographs store = new MemoryPhotographs();
        PhotographyService photography = new PhotographyService(match, items, store);
        photography.registerCamera(new CameraState(camera.id(), 28));
        items.transfer(alice, lens.id(), new ItemLocation.Contained(camera.id(), 0), 2);
        photography.installLens(camera.id(), lens.id(), new LensState(28, 50));
        items.transfer(alice, film.id(), new ItemLocation.Contained(camera.id(), 1), 2);
        photography.installFilm(camera.id(), film.id(), FilmState.Type.COLOR);

        var exposure = photography.beginExposure(alice, camera.id(), 35, false,
            net.methanium.veiled.game.MatchPhase.FREE_DAY, 3);
        UUID cassetteId = photography.finishExposure(alice, exposure.exposureId(), new byte[] {1}, 4);
        assertEquals(ExposureStatus.COMMITTED, photography.exposure(exposure.exposureId()).status());
        assertEquals(cassetteId, photography.finishExposure(alice, exposure.exposureId(), new byte[] {2}, 5));
        assertEquals(19, photography.filmState(film.id()).remainingExposures());

        items.transfer(alice, film.id(), new ItemLocation.Held(alice, 2), 6);
        items.transfer(alice, film.id(), new ItemLocation.Contained(camera.id(), 1), 7);
        photography.installFilm(camera.id(), film.id(), FilmState.Type.COLOR);
        assertEquals(19, photography.filmState(film.id()).remainingExposures());

        items.moveFromSystem(cassetteId, new ItemLocation.Held(alice, 3), 8);
        photography.onNightStarted(9);
        assertEquals(ItemKind.PHOTOGRAPH, items.require(cassetteId).kind());
        long developedRevision = items.require(cassetteId).revision();
        photography.developEligiblePhotographs(10);
        assertEquals(cassetteId, items.require(cassetteId).id());
        assertEquals(developedRevision, items.require(cassetteId).revision());
        var folder = items.create(ItemKind.DOCUMENT_FOLDER, new ItemLocation.Held(alice, 4), 0, 9);
        items.transfer(alice, cassetteId, new ItemLocation.Contained(folder.id(), 0), 10);
        assertArrayEquals(new byte[] {1}, photography.readDevelopedPhoto(alice, cassetteId));
    }

    @Test
    void exposureUploadedAfterNightStillDevelopsUsingCaptureTick() throws IOException {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        ItemService items = new ItemService(match, new ItemCustodyService());
        var camera = items.create(ItemKind.CAMERA, new ItemLocation.Held(alice, 0), 0, 1);
        var lens = items.create(ItemKind.LENS, new ItemLocation.Held(alice, 1), 0, 1);
        var film = items.create(ItemKind.FILM_COLOR, new ItemLocation.Held(alice, 2), 0, 1);
        var photography = new PhotographyService(match, items, new MemoryPhotographs());
        photography.registerCamera(new CameraState(camera.id(), 28));
        items.transfer(alice, lens.id(), new ItemLocation.Contained(camera.id(), 0), 2);
        photography.installLens(camera.id(), lens.id(), new LensState(28, 50));
        items.transfer(alice, film.id(), new ItemLocation.Contained(camera.id(), 1), 2);
        photography.installFilm(camera.id(), film.id(), FilmState.Type.COLOR);

        var exposure = photography.beginExposure(alice, camera.id(), 35, false,
            MatchPhase.FREE_DAY, 3);
        photography.onNightStarted(10);
        UUID photographId = photography.finishExposure(alice, exposure.exposureId(), new byte[] {1}, 11);

        assertEquals(ItemKind.PHOTOGRAPH, items.require(photographId).kind());

        var laterExposure = photography.beginExposure(alice, camera.id(), 35, false,
            MatchPhase.FREE_DAY, 12);
        UUID laterCassetteId = photography.finishExposure(alice, laterExposure.exposureId(), new byte[] {2}, 13);
        assertEquals(ItemKind.CASSETTE, items.require(laterCassetteId).kind());
    }

    @Test
    void invalidImageDoesNotConsumeFilmOrCommitAnExposure() {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        ItemService items = new ItemService(match, new ItemCustodyService());
        var camera = items.create(ItemKind.CAMERA, new ItemLocation.Held(alice, 0), 0, 1);
        var lens = items.create(ItemKind.LENS, new ItemLocation.Held(alice, 1), 0, 1);
        var film = items.create(ItemKind.FILM_BW, new ItemLocation.Held(alice, 2), 0, 1);
        var photographs = new PhotographyService(match, items, new MemoryPhotographs());
        photographs.registerCamera(new CameraState(camera.id(), 28));
        items.transfer(alice, lens.id(), new ItemLocation.Contained(camera.id(), 0), 2);
        photographs.installLens(camera.id(), lens.id(), new LensState(28, 50));
        items.transfer(alice, film.id(), new ItemLocation.Contained(camera.id(), 1), 2);
        photographs.installFilm(camera.id(), film.id(), FilmState.Type.BLACK_AND_WHITE);
        var exposure = photographs.beginExposure(alice, camera.id(), 28, false,
            net.methanium.veiled.game.MatchPhase.FREE_DAY, 3);

        assertThrows(IllegalArgumentException.class,
            () -> photographs.finishExposure(alice, exposure.exposureId(), new byte[0], 4));
        assertEquals(20, photographs.filmState(film.id()).remainingExposures());
        assertEquals(ExposureStatus.RESERVED, photographs.exposure(exposure.exposureId()).status());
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
