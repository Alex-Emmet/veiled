package net.methanium.veiled.client.hosting;

import com.mojang.blaze3d.platform.InputConstants;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;
import net.methanium.veiled.client.screen.cartography.viewer.CartographyPanel;
import net.methanium.veiled.client.screen.cartography.viewer.CartographyViewerLayout;
import net.methanium.veiled.client.screen.cartography.viewer.PublishedCartographyBrowser;
import net.methanium.veiled.client.screen.cartography.viewer.PublishedCartographyScreen;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.HostingConfiguration;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.archive.CartographyPreviewPages;
import net.methanium.veiled.hosting.catalogue.archive.PackageFile;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.hosting.catalogue.json.MapFamilyJson;
import net.methanium.veiled.hosting.catalogue.json.MapVersionPageJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.release.IndexedMapRelease;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.spatial.PublishedCartographyService;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.contents.TranslatableContents;

@SuppressWarnings("UnstableApiUsage")
public final class PagedCataloguePreviewClientGameTest implements FabricClientGameTest {
    private static final String MAP_ID = "breakwater";
    private static final int SIZE = 4096;
    private static final int WATER = 0xFF326C83, LAND = 0xFF76955D, TOWN = 0xFFC68A56;
    private static final System.Logger LOGGER = System.getLogger(PagedCataloguePreviewClientGameTest.class.getName());

    @Override
    public void runTest(ClientGameTestContext context) {
        var originalScreen = context.computeOnClient(client -> client.gui.screen());
        var originalConfig = context.computeOnClient(client -> PrivateHosting.configuration());
        try (var fixture = new CatalogueFixture()) {
            var configuration = PrivateHosting.class.getDeclaredField("configuration");
            configuration.setAccessible(true);
            var catalogue = context.computeOnClient(client -> {
                try {
                    configuration.set(null, new HostingConfiguration(originalConfig.publicServerAddress(),
                        originalConfig.relayHost(), originalConfig.relayControlPort(), originalConfig.relayDataPort(),
                        originalConfig.relayVoicePort(), fixture.origin(), originalConfig.relayTls(), false));
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
                if (client.player != null) throw new AssertionError("Expected a standalone catalogue");
                var screen = new HostCatalogueScreen(originalScreen);
                client.gui.setScreen(screen);
                return screen;
            });
            try {
                context.waitFor(client -> button(catalogue, "hosting.veiled.preview") != null);
                LOGGER.log(System.Logger.Level.INFO, "Hosted preview capture: catalogue ready");
                holdForCapture(context, 22);
                context.runOnClient(client -> click(catalogue, "hosting.veiled.preview"));
                context.waitFor(client -> client.gui.screen() instanceof CartographyPanel);
                var preview = context.computeOnClient(client -> (CartographyPanel) client.gui.screen());

                awaitRaster(context, "hosted-preview-fit", LAND);
                var cursor = context.computeOnClient(client -> {
                    var viewport = CartographyViewerLayout.compute(preview.width, preview.height - 60, SIZE, SIZE, false).viewport();
                    double x = viewport.left() + 0.87 * viewport.width();
                    double y = viewport.top() + 0.14 * viewport.height();
                    return new double[] {x * client.getWindow().getScreenWidth() / preview.width,
                        y * client.getWindow().getScreenHeight() / preview.height};
                });
                context.getInput().setCursorPos(cursor[0], cursor[1]);
                holdForCapture(context, 8);
                var before = Set.copyOf(fixture.blocks);
                LOGGER.log(System.Logger.Level.INFO, "Hosted preview capture: zooming after {0} blocks", before.size());
                double fittedScale = context.computeOnClient(client -> scale(preview));
                context.getInput().scroll(20);
                double zoomedScale = context.computeOnClient(client -> scale(preview));
                if (zoomedScale <= fittedScale) throw new AssertionError("Mouse wheel did not zoom the preview");

                context.waitFor(client -> fixture.blocks.stream().anyMatch(block -> !before.contains(block)));
                awaitRaster(context, "hosted-preview-zoom", TOWN);
                holdForCapture(context, 35);
                LOGGER.log(System.Logger.Level.INFO, "Hosted preview capture: closing the zoomed map with Escape");
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitFor(client -> client.gui.screen() == catalogue);
                holdForCapture(context, 25);

                int blockCount = Math.toIntExact((fixture.root.archive().bytes() - 1) / CartographyPreviewPages.BLOCK_BYTES + 1);
                var after = Set.copyOf(fixture.blocks);
                var newBlocks = after.stream().filter(block -> !before.contains(block)).sorted().toList();
                if (before.isEmpty() || newBlocks.isEmpty() || after.size() >= blockCount || !fixture.unexpectedRequests.isEmpty()) {
                    throw new AssertionError("Expected bounded descriptor and viewport requests, got " + before.size()
                        + " before zoom and " + after.size() + "/" + blockCount + " total blocks, unexpected requests "
                        + fixture.unexpectedRequests);
                }
                LOGGER.log(System.Logger.Level.INFO, "Hosted preview capture: returned to catalogue. Blocks before zoom: {0}. "
                    + "New blocks: {1}. Total requested: {2}/{3}. Whole archive requests: 0.",
                    before.size(), newBlocks, after.size(), blockCount);
            } finally {
                context.runOnClient(client -> {
                    var current = client.gui.screen();
                    if (current instanceof CartographyPanel) current.onClose();
                    catalogue.onClose();
                    try {
                        configuration.set(null, originalConfig);
                    } catch (IllegalAccessException failure) {
                        throw new AssertionError(failure);
                    }
                });
            }
            verifyInGamePreview(context, fixture);
        } catch (IOException | ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static void verifyInGamePreview(ClientGameTestContext context, CatalogueFixture fixture)
            throws IOException, ReflectiveOperationException {
        fixture.blocks.clear();
        var origin = PublishedCartographyService.class.getDeclaredField("origin");
        origin.setAccessible(true);
        try (var world = context.worldBuilder().createServer(net.methanium.veiled.TestServerProperties.ephemeralPort());
                var connection = world.connect()) {
            world.runOnServer(server -> {
                try {
                    origin.set(ServerRuntime.get(server).publishedCartography(), fixture.origin());
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
            });
            context.waitFor(client -> client.player != null && ClientRoomState.view() != null);
            var screen = context.computeOnClient(client -> {
                var browser = new PublishedCartographyScreen(null);
                client.gui.setScreen(browser);
                return browser;
            });
            context.waitFor(client -> inGamePreviewButton(screen) != null);
            context.runOnClient(client -> inGamePreviewButton(screen)
                .onPress(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_SPACE, 0, 0)));
            awaitRaster(context, "hosted-in-game-preview", LAND);
            context.runOnClient(client -> screen.onClose());
            if (fixture.blocks.isEmpty() || !fixture.unexpectedRequests.isEmpty()) {
                throw new AssertionError("Expected in-game preview blocks and no archive request: " + fixture.unexpectedRequests);
            }
            LOGGER.log(System.Logger.Level.INFO, "In-game preview rendered with {0} verified blocks and zero whole archive requests.",
                fixture.blocks.size());
        }
    }

    private static Button inGamePreviewButton(PublishedCartographyScreen screen) {
        return screen.children().stream().filter(PublishedCartographyBrowser.class::isInstance)
            .map(PublishedCartographyBrowser.class::cast).flatMap(browser -> Screens.getWidgets(browser).stream())
            .filter(Button.class::isInstance).map(Button.class::cast)
            .filter(button -> button.active && button.getMessage().getString().equals("Breakwater · 1"))
            .findFirst().orElse(null);
    }

    private static double scale(CartographyPanel preview) {
        try {
            var transform = CartographyPanel.class.getDeclaredMethod("transform");
            transform.setAccessible(true);
            return ((MapCanvasTransform) transform.invoke(preview)).scale();
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static void holdForCapture(ClientGameTestContext context, int ticks) {
        if (Boolean.getBoolean("veiled.capturePagedPreview")) context.waitTicks(ticks);
    }

    private static void awaitRaster(ClientGameTestContext context, String name, int color) throws IOException {
        for (int attempt = 0; attempt < 30; attempt++) {
            context.waitTicks(2);
            var screenshot = context.takeScreenshot(name);
            var image = ImageIO.read(screenshot.toFile());
            int matches = 0;
            for (int y = image.getHeight() / 4; y < 3 * image.getHeight() / 4; y += 2) {
                for (int x = image.getWidth() / 4; x < 3 * image.getWidth() / 4; x += 2) {
                    if (image.getRGB(x, y) == color && ++matches >= 100) return;
                }
            }
        }
        throw new AssertionError("Preview raster never rendered the expected color in " + name);
    }

    private static Button button(Screen screen, String key) {
        return Screens.getWidgets(screen).stream().filter(Button.class::isInstance).map(Button.class::cast)
            .filter(widget -> widget.visible && widget.active && widget.getMessage().getContents() instanceof TranslatableContents text
                && text.getKey().equals(key)).findFirst().orElse(null);
    }

    private static void click(Screen screen, String key) {
        var button = button(screen, key);
        if (button == null || !screen.mouseClicked(new MouseButtonEvent(button.getX() + button.getWidth() / 2.0,
                button.getY() + button.getHeight() / 2.0, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false)) {
            throw new AssertionError("Could not click " + key);
        }
    }

    private static CartographyDefinition book() {
        var tiles = new ArrayList<PixelTile>();
        var cells = new int[PixelTile.CELLS];
        for (int y = 0; y < SIZE / PixelTile.SIZE; y++) {
            for (int x = 0; x < SIZE / PixelTile.SIZE; x++) {
                for (int i = 0; i < cells.length; i++) {
                    int px = x * PixelTile.SIZE + i % PixelTile.SIZE;
                    int py = y * PixelTile.SIZE + i / PixelTile.SIZE;
                    double shore = 1000 + 360 * Math.sin(py / 460.0) + 90 * Math.cos(py / 89.0);
                    int color = px < shore ? WATER : px > 2700 && py < 1050 ? TOWN : LAND;
                    if ((px + py) % 71 < 4) color -= 0x00101010;
                    if (px > shore && (px % 192 < 10 || py % 192 < 10)) color = 0xFFE4D5A6;
                    cells[i] = color;
                }
                tiles.add(PixelTile.encode(x, y, cells));
            }
        }
        var drawing = new MapDrawing(new PixelLayer(tiles), List.of());
        var page = new MapPage("base", "Breakwater", SIZE, SIZE, new MapProjection(0, 0, 0, 0, 1, 1),
            drawing, List.of(), List.of());
        return new CartographyDefinition(page.id(), false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page));
    }

    private static final class CatalogueFixture implements AutoCloseable {
        private final Path directory = Files.createTempDirectory("veiled-paged-preview");
        private final Path archive = directory.resolve("cartography.bin");
        private final Path tree = directory.resolve("cartography.pages");
        private final Set<Integer> blocks = ConcurrentHashMap.newKeySet();
        private final ConcurrentLinkedQueue<URI> unexpectedRequests = new ConcurrentLinkedQueue<>();
        private final CartographyPreviewPages.Root root;
        private final HttpServer server;

        CatalogueFixture() throws IOException {
            CartographyArchive.write(archive, book());
            var reference = new CartographyArchiveRef(CartographyArchiveRef.FORMAT, Files.size(archive), PackageHashes.sha256(archive));
            try (var scratch = PackageScratch.track(directory)) {
                root = CartographyPreviewPages.build(archive, tree, reference,
                    new CartographyPreviewPages.PackageManifestIdentity(MAP_ID, 1, 1, "base"), scratch, () -> {});
            }
            byte[] descriptor = CartographyPreviewPages.encode(root);
            var file = new PackageFile(CartographyPreviewPages.ROOT_PATH, descriptor.length, PackageHashes.sha256(descriptor));
            var selection = new InstalledMapSelection("a".repeat(64), MAP_ID, 1, MAP_ID, 1);
            var compatibility = HostCompatibility.current(List.of("minecraft:overworld")).withRuntimePreparationFormat(null);
            var release = new MapRelease(MAP_ID, "Breakwater", "Harbour and town map", 12, selection, 1,
                compatibility, file, null, 3);
            var indexed = new IndexedMapRelease(release, "1", 1, true, 1);
            var family = new MapFamily(new MapFamilyKey(new UUID(0, 1), "fixture", MAP_ID), release.displayName(), List.of(indexed));
            byte[] families = MapFamilyJson.encode(List.of(family)).toString().getBytes(StandardCharsets.UTF_8);
            byte[] versions = MapVersionPageJson.encode(List.of(family));
            byte[] releaseJson = VersionedCatalogueJson.releaseJson(release).toString().getBytes(StandardCharsets.UTF_8);

            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try (exchange) {
                    var request = exchange.getRequestURI();
                    byte[] bytes;
                    switch (request.getPath()) {
                        case "/v6/map-families" -> bytes = families;
                        case "/v6/map-versions", "/v6/map-versions/" + MAP_ID -> bytes = versions;
                        case "/v6/map-releases/" + MAP_ID -> bytes = releaseJson;
                        default -> {
                            if (request.getPath().equals("/v1/map-previews/" + file.sha256())) {
                                bytes = descriptor;
                            } else if (request.getPath().equals("/v1/map-preview-pages/" + file.sha256())
                                    && request.getRawQuery() != null && request.getRawQuery().matches("page=[0-9]+")) {
                                int block = Integer.parseInt(request.getRawQuery().substring(5));
                                bytes = CartographyPreviewPages.response(archive, tree, root, block);
                                blocks.add(block);
                            } else {
                                unexpectedRequests.add(request);
                                exchange.sendResponseHeaders(404, -1);
                                return;
                            }
                        }
                    }
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                }
            });
            server.start();
        }

        URI origin() {
            return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        }

        @Override
        public void close() throws IOException {
            server.stop(0);
            Files.deleteIfExists(tree);
            Files.deleteIfExists(archive);
            Files.deleteIfExists(directory);
        }
    }
}
