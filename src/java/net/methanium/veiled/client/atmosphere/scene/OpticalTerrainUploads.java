package net.methanium.veiled.client.atmosphere.scene;

import java.util.Set;
import java.util.function.LongConsumer;
import net.methanium.veiled.client.atmosphere.scene.model.OpticalModelAtlas;
import net.irisshaders.iris.gl.image.GlImage;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainPublication.PublicationResult;
import net.minecraft.core.SectionPos;
import org.lwjgl.opengl.GL45C;

final class OpticalTerrainUploads {
    private static final int SIZE = RendererContract.SCENE_TILE_SIZE;
    private static final long TILE_BYTES = (long) SIZE * SIZE * SIZE * Integer.BYTES;
    private static final int[] EMPTY_TILE = new int[SIZE * SIZE * SIZE];

    private final GlImage baseline, validity, atlasFaces;
    private final int captureExtent, textureSize;
    private final boolean available;
    private final OpticalModelAtlas atlas;
    private final OpticalTerrainPublication publication;
    private final OpticalTileChanges tileChanges;
    private final LongConsumer skyLightChanged;
    private int uploadedTiles;

    OpticalTerrainUploads(Set<GlImage> images, int extent, OpticalModelAtlas atlas, OpticalTerrainPublication publication,
            OpticalTileChanges tileChanges, LongConsumer skyLightChanged) {
        baseline = find(images, "veiledOpticalBaseline");
        validity = find(images, "veiledOpticalValidity");
        atlasFaces = find(images, "veiledSceneCubeFaces");

        int wideExtent = extent + RendererContract.WIDE_LOCAL_CAPTURE_EXTRA;
        boolean wide = volumeMatches(wideExtent + SIZE);
        captureExtent = wide ? wideExtent : extent;
        textureSize = captureExtent + SIZE;
        available = volumeMatches(textureSize)
            && matches(atlasFaces, RendererContract.SCENE_TERRAIN_WIDTH, RendererContract.SCENE_CUBE_CAPACITY, 0, GL45C.GL_RGBA32UI)
            && matches(find(images, "veiledLightSources"), RendererContract.lightSourceWidth(extent),
                RendererContract.lightSourceRows(extent, wide), 0, GL45C.GL_R32UI);
        this.atlas = atlas;
        this.publication = publication;
        this.tileChanges = tileChanges;
        this.skyLightChanged = skyLightChanged;
    }

    int captureExtent() { return captureExtent; }
    boolean available() { return available; }

    private boolean volumeMatches(int size) {
        return matches(baseline, size, size, size, GL45C.GL_RG32UI)
            && matches(validity, size, size, size, GL45C.GL_R32UI);
    }

    void beginFrame() { uploadedTiles = 0; }
    int uploadedTiles() { return uploadedTiles; }
    int pendingTiles() { return publication.pendingTiles(); }
    boolean hasWork() { return publication.hasWork() || tileChanges.hasLightUpdates(); }

    long textureSlot(long key) {
        return SectionPos.asLong(Math.floorMod(SectionPos.x(key) * SIZE, textureSize),
            Math.floorMod(SectionPos.y(key) * SIZE, textureSize),
            Math.floorMod(SectionPos.z(key) * SIZE, textureSize));
    }

    PublicationResult upload(SceneCaptureBudget budget, LongConsumer retireTile) {
        try (var unpack = new OpticalPixelUnpack()) {
            var level = publication.level();
            boolean geometry = false;
            // The full reset is a GPU-side fill with no client transfer, so it cannot be split across frames.
            if (publication.resetPending()) {
                GL45C.glClearTexImage(validity.getId(), 0, GL45C.GL_RED_INTEGER, GL45C.GL_UNSIGNED_INT, (int[]) null);
                verifyOpticalUpload("terrain validity reset");
                publication.acknowledgeReset();
                geometry = true;
            }
            for (var candidate : publication.candidates()) {
                long section = candidate.geometry().section();
                if (!publication.current(candidate.geometry())) publication.cancel(candidate.geometry().slot());
                else if (!candidate.tile().resident().stillCurrent(level, section)) retireTile.accept(section);
            }
            geometry |= clearInvalidatedSlots(budget);
            if (!publication.safetyComplete()) return new PublicationResult(false, geometry, false, publication.hasStaged());

            boolean light = refreshLights(budget, retireTile);
            geometry |= clearInvalidatedSlots(budget);
            if (!publication.safetyComplete()) return new PublicationResult(false, geometry, light, publication.hasStaged());

            boolean deferred = !budget.reserveTransfer(atlas.uploadBytes());
            if (!deferred) {
                long bytes = atlas.uploadBytes();
                atlas.upload(atlasFaces.getId());
                budget.submitted(bytes);
                verifyOpticalUpload("terrain models");
            }
            for (var candidate : publication.candidates()) {
                if (deferred || !budget.reserveTransfer(3 * TILE_BYTES)) {
                    deferred = true;
                    break;
                }
                var stamp = candidate.geometry();
                var tile = candidate.tile();
                var product = tile.captureLights(stamp, tileChanges.lightRevision(stamp.section()));
                if (!product.current(level, publication.epoch(), tileChanges) || !publication.accepts(candidate, product.revision())) {
                    deferred = true;
                    break;
                }
                long slot = stamp.slot();
                try {
                    tile.uploadMaterials(baseline.getId(), SectionPos.x(slot), SectionPos.y(slot), SectionPos.z(slot));
                    product.upload(validity.getId(), SectionPos.x(slot), SectionPos.y(slot), SectionPos.z(slot));
                    budget.submitted(3 * TILE_BYTES);
                    verifyOpticalUpload("terrain tile");
                } catch (RuntimeException failure) {
                    publication.uploadFailed(slot);
                    throw failure;
                }
                if (!publication.commit(candidate, product.revision())) {
                    publication.uploadFailed(slot);
                    throw new IllegalStateException("Optical terrain ownership changed during upload");
                }
                tile.publishLight(product);
                geometry = true;
                uploadedTiles++;
            }
            return new PublicationResult(publication.safetyComplete(), geometry, light, deferred || publication.hasStaged());
        }
    }

    private boolean clearInvalidatedSlots(SceneCaptureBudget budget) {
        boolean cleared = false;
        for (long slot : publication.clearSlots()) {
            if (!budget.reserveTransfer(TILE_BYTES)) break;
            GL45C.glTextureSubImage3D(validity.getId(), 0, SectionPos.x(slot), SectionPos.y(slot), SectionPos.z(slot),
                SIZE, SIZE, SIZE, GL45C.GL_RED_INTEGER, GL45C.GL_UNSIGNED_INT, EMPTY_TILE);
            budget.submitted(TILE_BYTES);
            verifyOpticalUpload("terrain validity clear");
            publication.acknowledgeClear(slot);
            cleared = true;
            uploadedTiles++;
        }
        return cleared;
    }

    // A committed tile with a stale light revision is either refreshed now or made unknown before partial readiness.
    private boolean refreshLights(SceneCaptureBudget budget, LongConsumer retireTile) {
        var level = publication.level();
        boolean uploaded = false, first = true;
        for (long section : tileChanges.lightUpdates()) {
            var visible = publication.committed(section);
            if (visible == null) {
                if (publication.staged(section, textureSlot(section)) == null) retireTile.accept(section);
                continue;
            }
            var tile = visible.tile();
            if (!tile.resident().stillCurrent(level, section)) {
                retireTile.accept(section);
                continue;
            }
            if (!first && !budget.hasCpuTime()) {
                publication.demoteForLightRepair(section);
                continue;
            }
            first = false;
            var product = tile.captureLights(visible.geometry(), tileChanges.lightRevision(section));
            if (!product.current(level, publication.epoch(), tileChanges)
                    || product.changed() && !budget.reserveTransfer(TILE_BYTES)) {
                publication.demoteForLightRepair(section);
                continue;
            }
            if (product.changed()) {
                long slot = visible.geometry().slot();
                product.upload(validity.getId(), SectionPos.x(slot), SectionPos.y(slot), SectionPos.z(slot));
                budget.submitted(TILE_BYTES);
                verifyOpticalUpload("terrain light");
                uploaded = true;
                uploadedTiles++;
                if (product.skyChanged()) skyLightChanged.accept(section);
            }
            publication.lightPublished(section, product.revision());
            tile.publishLight(product);
        }
        return uploaded;
    }

    private static void verifyOpticalUpload(String stage) {
        int error = GL45C.glGetError();
        if (error != GL45C.GL_NO_ERROR) {
            throw new IllegalStateException(stage + " upload failed with OpenGL error 0x" + Integer.toHexString(error));
        }
    }

    private static GlImage find(Set<GlImage> images, String name) {
        return images.stream().filter(image -> image.getName().equals(name)).findFirst().orElse(null);
    }

    private static boolean matches(GlImage image, int width, int height, int depth, int format) {
        if (image == null) return false;
        int texture = image.getId();
        return GL45C.glGetTextureLevelParameteri(texture, 0, GL45C.GL_TEXTURE_INTERNAL_FORMAT) == format
            && GL45C.glGetTextureLevelParameteri(texture, 0, GL45C.GL_TEXTURE_WIDTH) == width
            && GL45C.glGetTextureLevelParameteri(texture, 0, GL45C.GL_TEXTURE_HEIGHT) == height
            && (depth == 0 || GL45C.glGetTextureLevelParameteri(texture, 0, GL45C.GL_TEXTURE_DEPTH) == depth);
    }
}
