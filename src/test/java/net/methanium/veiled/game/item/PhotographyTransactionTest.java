package net.methanium.veiled.game.item;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.MatchPhase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.items.item.transaction.ItemCustodyService;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import net.methanium.veiled.game.items.photography.CameraState;
import net.methanium.veiled.game.items.photography.CameraRejectedException;
import net.methanium.veiled.game.items.photography.CameraRejectionReason;
import net.methanium.veiled.game.items.photography.ExposureStatus;
import net.methanium.veiled.game.items.photography.FilmState;
import net.methanium.veiled.game.items.photography.LensState;
import net.methanium.veiled.game.items.photography.PhotographRepository;
import net.methanium.veiled.game.items.photography.PhotographyService;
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
            case EXPOSURE_PENDING -> photography.beginExposure(player, camera.id(), 35, false, MatchPhase.FREE_DAY, 2);
            default -> { }
        }
        var filmBefore = items.require(film.id());
        var flashBefore = items.require(flash.id());
        var rejected = assertThrows(CameraRejectedException.class, () -> photography.beginExposure(player, camera.id(),
            35, true, MatchPhase.FREE_DAY, 3));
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
        var fixture = equipped(ItemKind.FILM_COLOR, FilmState.Type.COLOR);

        var exposure = fixture.photography().beginExposure(fixture.player(), fixture.camera().id(), 35, false,
            net.methanium.veiled.game.session.state.MatchPhase.FREE_DAY, 3);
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

        var exposure = fixture.photography().beginExposure(fixture.player(), fixture.camera().id(), 35, false,
            MatchPhase.FREE_DAY, 3);
        fixture.photography().onNightStarted(10);
        UUID photographId = fixture.photography().finishExposure(fixture.player(), exposure.exposureId(), new byte[] {1}, 11);

        assertEquals(ItemKind.PHOTOGRAPH, fixture.items().require(photographId).kind());

        var laterExposure = fixture.photography().beginExposure(fixture.player(), fixture.camera().id(), 35, false,
            MatchPhase.FREE_DAY, 12);
        UUID laterCassetteId = fixture.photography().finishExposure(fixture.player(), laterExposure.exposureId(), new byte[] {2}, 13);
        assertEquals(ItemKind.CASSETTE, fixture.items().require(laterCassetteId).kind());
    }

    @Test
    void invalidImageDoesNotConsumeFilmOrCommitAnExposure() {
        var fixture = equipped(ItemKind.FILM_BW, FilmState.Type.BLACK_AND_WHITE);
        var exposure = fixture.photography().beginExposure(fixture.player(), fixture.camera().id(), 28, false,
            net.methanium.veiled.game.session.state.MatchPhase.FREE_DAY, 3);

        assertThrows(IllegalArgumentException.class,
            () -> fixture.photography().finishExposure(fixture.player(), exposure.exposureId(), new byte[0], 4));
        assertEquals(20, fixture.photography().filmState(fixture.film().id()).remainingExposures());
        assertEquals(ExposureStatus.RESERVED, fixture.photography().exposure(exposure.exposureId()).status());
    }

    private record Equipped(UUID player, ItemService items, net.methanium.veiled.game.items.item.model.MatchItem camera,
            net.methanium.veiled.game.items.item.model.MatchItem film, PhotographyService photography) {}

    private static Equipped equipped(ItemKind filmKind, FilmState.Type filmType) {
        var fixture = ItemFixture.create();
        var alice = fixture.actor();
        var items = fixture.items();
        var camera = items.create(ItemKind.CAMERA, new ItemLocation.Held(alice, 0), 0, 1);
        var lens = items.create(ItemKind.LENS, new ItemLocation.Held(alice, 1), 0, 1);
        var film = items.create(filmKind, new ItemLocation.Held(alice, 2), 0, 1);
        var photography = new PhotographyService(fixture.match(), items, new MemoryPhotographs());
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
