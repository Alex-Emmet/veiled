package net.methanium.veiled.game.items.photography;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import net.methanium.veiled.game.items.item.model.MatchItem;

final class CameraEquipmentService {
    private final ItemService items;
    private final Map<UUID, CameraState> cameras = new HashMap<>();
    private final Map<UUID, LensState> lenses = new HashMap<>();
    private final Map<UUID, FilmState> films = new HashMap<>();

    CameraEquipmentService(ItemService items) { this.items = items; }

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
            List<ItemMutation.Move> moves, long tick) {
        items.applyAndCreate(moves, List.of(), tick, prepareAttachment(cameraId, slot, itemId));
    }

    private PreparedItemCompanion prepareAttachment(UUID cameraId, int slot, UUID itemId) {
        MatchItem attachment = items.require(itemId);
        MatchItem cameraItem = items.require(cameraId);
        validateAttachment(cameraId, slot, itemId);
        CameraState camera = requireCamera(cameraId);
        LensState lens = slot == 0 ? lenses.get(itemId) : null;
        FilmState film = slot == 1 ? films.get(itemId) : null;
        CameraState nextCamera = lens == null ? camera
            : new CameraState(cameraId, lens.clamp(camera.focalLengthMm()));
        FilmState newFilm = slot == 1 && film == null ? new FilmState(itemId,
            attachment.kind() == ItemKind.FILM_BW ? FilmState.Type.BLACK_AND_WHITE : FilmState.Type.COLOR,
            attachment.remainingUses()) : null;

        return new PreparedItemCompanion() {
            @Override public void validateCurrent() {
                if (items.require(cameraId) != cameraItem || items.require(itemId) != attachment
                        || cameras.get(cameraId) != camera || slot == 0 && lenses.get(itemId) != lens
                        || slot == 1 && films.get(itemId) != film) {
                    throw new IllegalStateException("Camera attachment changed before installation");
                }
            }

            @Override public void applyPrepared() {
                if (nextCamera != camera) cameras.put(cameraId, nextCamera);
                if (newFilm != null) films.put(itemId, newFilm);
            }
        };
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

    public FilmState filmState(UUID filmId) { return requireFilm(filmId); }

    public double focalLengthMm(UUID cameraId) { return requireCamera(cameraId).focalLengthMm(); }

    CameraState requireCamera(UUID cameraId) {
        CameraState camera = cameras.get(cameraId);
        if (camera == null) throw new IllegalArgumentException("Unknown camera");
        return camera;
    }

    LensState requireLens(UUID lensId) {
        LensState lens = lenses.get(lensId);
        if (lens == null) throw new IllegalStateException("Camera has no lens");
        return lens;
    }

    private LensState requireRegisteredLens(UUID lensId) {
        LensState lens = lenses.get(lensId);
        if (lens == null) throw new IllegalStateException("Lens was not initialized");
        return lens;
    }

    FilmState requireFilm(UUID filmId) {
        FilmState film = films.get(filmId);
        if (film == null) throw new IllegalStateException("Camera has no film");
        return film;
    }

    void requireContained(UUID cameraId, UUID itemId, int slot, ItemKind kind) {
        var item = items.require(itemId);
        if (item.kind() != kind || !item.location().equals(new ItemLocation.Contained(cameraId, slot))) {
            throw new IllegalArgumentException("Camera attachment is invalid");
        }
    }

    UUID requireAttachment(UUID cameraId, int slot, ItemKind kind) {
        UUID itemId = items.containers().itemAt(items, cameraId, slot);
        if (itemId == null || kind != null && items.require(itemId).kind() != kind) {
            throw new IllegalStateException("Camera attachment is missing or invalid");
        }
        return itemId;
    }

    void requireHeld(UUID itemId, UUID player, ItemKind kind) {
        var item = items.require(itemId);
        if (item.kind() != kind || !(item.location() instanceof ItemLocation.Held held)
                || !held.playerId().equals(player)) throw new IllegalArgumentException("Item is not held");
    }

    void setFocalLength(UUID cameraId, double focal) { cameras.put(cameraId, new CameraState(cameraId, focal)); }

    PreparedItemCompanion prepareFilmConsumption(FilmState film, FilmState consumed) {
        return new PreparedItemCompanion() {
            @Override public void validateCurrent() {
                if (films.get(film.filmId()) != film) throw new IllegalStateException("Film changed before exposure");
            }

            @Override public void applyPrepared() {
                films.put(film.filmId(), consumed);
            }
        };
    }
}
