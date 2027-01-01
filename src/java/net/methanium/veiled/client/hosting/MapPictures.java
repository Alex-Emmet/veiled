package net.methanium.veiled.client.hosting;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.PublishedCatalogue;
import net.methanium.veiled.hosting.catalogue.archive.CartographyPreviewPages;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaManifestCodec;
import net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/** Small map pictures: the panorama's starting view, or the drawn map when it has no panorama. */
public final class MapPictures {
    private static final int WIDTH = 512, HEIGHT = 288, CAPACITY = 24;
    private static final int PAPER = 0xFFE9DAB4;
    private static final WorldIoExecutor WORK = new WorldIoExecutor("Veiled-Map-Pictures", CAPACITY);
    private static final Map<String, Identifier> ready = new LinkedHashMap<>(16, .75f, true);
    /** Digests being loaded, and those that failed until the next reload. */
    private static final Map<String, Boolean> requested = new HashMap<>();

    private MapPictures() {}

    static WorldIoExecutor work() { return WORK; }

    public static Identifier of(MapRelease release) {
        String digest = release.panorama() != null ? release.panorama().reference().contentDigest()
            : release.preview() != null ? release.preview().sha256() : null;
        if (digest == null) return null;
        var picture = ready.get(digest);
        if (picture == null && requested.putIfAbsent(digest, true) == null) {
            var job = WORK.submit(() -> load(release));
            if (job.admitted()) job.completion().whenComplete((image, failure) -> Minecraft.getInstance().execute(() -> accept(digest, image, failure)));
            else requested.remove(digest);
        }
        return picture;
    }
    public static Identifier of(MapPanoramaRef panorama) { return panorama == null ? null : ready.get(panorama.contentDigest()); }

    /** Keeps a picture of a panorama the client already downloaded for the current room. */
    public static void remember(MapPanoramaRef panorama, Path root) {
        String digest = panorama.contentDigest();
        try {
            var image = crop(Files.readAllBytes(root.resolve("faces/" + face(panorama.initialYaw()).toLowerCase(java.util.Locale.ROOT) + ".png")));
            Minecraft.getInstance().execute(() -> accept(digest, image, null));
        } catch (IOException failure) {
            net.methanium.veiled.Veiled.LOGGER.debug("Room panorama has no small picture", failure);
        }
    }

    private static void accept(String digest, NativeImage image, Throwable failure) {
        if (image == null) {
            net.methanium.veiled.Veiled.LOGGER.debug("Map picture is unavailable", failure);
            return;
        }
        requested.remove(digest);
        if (ready.containsKey(digest)) {
            image.close();
            return;
        }
        var id = Identifier.fromNamespaceAndPath("veiled", "map_picture/" + digest);
        Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(() -> "Veiled map picture", image));
        ready.put(digest, id);
        while (ready.size() > CAPACITY) {
            var oldest = ready.entrySet().iterator().next();
            ready.remove(oldest.getKey());
            Minecraft.getInstance().getTextureManager().release(oldest.getValue());
        }
    }
    public static void retry() { requested.values().removeIf(ignored -> true); }

    /** Fills the area with the middle of the picture. */
    public static void draw(GuiGraphicsExtractor graphics, Identifier picture, UiRect area) {
        int height = Math.min(HEIGHT, WIDTH * area.height() / area.width());
        int width = Math.min(WIDTH, HEIGHT * area.width() / area.height());
        graphics.blit(RenderPipelines.GUI_TEXTURED, picture, area.left(), area.top(), (WIDTH - width) / 2f, (HEIGHT - height) * .6f,
            area.width(), area.height(), width, height, WIDTH, HEIGHT, 0xFFFFFFFF);
    }

    private static NativeImage load(MapRelease release) throws Exception {
        var installed = PrivateHosting.packages().installed(release.selection());
        var origin = PrivateHosting.configuration().catalogueBaseUri();
        if (release.panorama() != null) {
            String face = face(release.panorama().reference().initialYaw());
            if (installed != null) return crop(installedFace(release, face));
            if (origin == null) throw new IOException("Catalogue unavailable");
            try (var catalogue = new PublishedCatalogue(origin)) { return crop(catalogue.panoramaFace(release, face)); }
        }

        if (installed != null) {
            try (var lease = PrivateHosting.packages().acquire(release.selection(), HostCompatibility.current(release.compatibility().requiredStemIds()))) {
                return drawn(lease.definition().cartography());
            }
        }
        if (origin == null) throw new IOException("Catalogue unavailable");
        try (var catalogue = new PublishedCatalogue(origin)) {
            if (!CartographyPreviewPages.ROOT_PATH.equals(release.preview().path())) return drawn(catalogue.preview(release));
            try (var opened = catalogue.openPagedPreview(release)) { return drawn(opened.document()); }
        }
    }

    private static byte[] installedFace(MapRelease release, String id) throws IOException {
        var root = PrivateHosting.packageRoot().resolve(release.selection().archiveSha256()).resolve(release.panorama().root());
        var manifest = PanoramaManifestCodec.decode(Files.readAllBytes(root.resolve("manifest.json")));
        var face = manifest.faces().stream().filter(value -> value.id().equals(id)).findFirst().orElseThrow();
        byte[] bytes = Files.readAllBytes(root.resolve(face.path()));
        if (!PackageHashes.sha256(bytes).equals(face.sha256())) throw new IOException("Panorama face integrity mismatch");
        return bytes;
    }

    private static String face(float yaw) {
        return switch (Math.floorMod(Math.round(yaw / 90), 4)) {
            case 0 -> "PZ";
            case 1 -> "NX";
            case 2 -> "NZ";
            default -> "PX";
        };
    }

    private static NativeImage crop(byte[] png) throws IOException {
        try (var face = NativeImage.read(png)) {
            var picture = new NativeImage(WIDTH, HEIGHT, false);
            int height = face.getWidth() * HEIGHT / WIDTH;
            face.resizeSubRectTo(0, (face.getHeight() - height) / 2, face.getWidth(), height, picture);
            return picture;
        }
    }

    private static NativeImage drawn(CartographyDefinition document) throws IOException {
        var page = document == null ? null : document.page(document.basePageId());
        if (page == null || page.drawing().pixels().tiles().isEmpty()) throw new IOException("The map has no drawn page");
        double scale = Math.max((double) page.width() / WIDTH, (double) page.height() / HEIGHT);
        double left = (page.width() - WIDTH * scale) / 2, top = (page.height() - HEIGHT * scale) / 2;
        // A coarse detail level keeps large maps from being read in full.
        int detail = Math.clamp((int) (Math.log(scale) / Math.log(2)), 0, RasterPageAddress.MAX_DETAIL), side = PixelTile.SIZE << detail;
        var picture = new NativeImage(WIDTH, HEIGHT, false);
        var tiles = new HashMap<Integer, int[]>();
        int tileRow = -1;
        for (int y = 0; y < HEIGHT; y++) {
            int sourceY = (int) Math.floor(top + (y + .5) * scale), row = Math.floorDiv(sourceY, side);
            if (row != tileRow) tiles.clear();
            tileRow = row;
            for (int x = 0; x < WIDTH; x++) {
                int sourceX = (int) Math.floor(left + (x + .5) * scale), color = 0;
                if (sourceX >= 0 && sourceY >= 0 && sourceX < page.width() && sourceY < page.height()) {
                    var cells = tiles.computeIfAbsent(sourceX / side, column -> {
                        var tile = new RasterPageAddress(column, row, detail).read(page.drawing().pixels());
                        return tile == null ? new int[0] : tile.decode();
                    });
                    if (cells.length > 0) color = cells[(sourceY % side >> detail) * PixelTile.SIZE + (sourceX % side >> detail)];
                }
                picture.setPixel(x, y, (color >>> 24) < 128 ? PAPER : color | 0xFF000000);
            }
        }
        return picture;
    }
}
