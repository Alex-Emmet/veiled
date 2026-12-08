package net.methanium.veiled.infrastructure.world.runtime;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.methanium.veiled.client.cartography.ClientLiveCartographyState;
import net.methanium.veiled.client.editor.CartographyEditClient;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.navigation.ClientPathSource;
import net.methanium.veiled.client.editor.navigation.PathEditorTool;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.fixtures.PathEditorClientFixtures;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.validation.MapWorldValidator;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.assembly.ServerStorageServices;
import net.methanium.veiled.server.connection.MinecraftPlayerAdapter;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.LobbyReleaseCodec;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyBootstrap;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyOwnership;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;

@SuppressWarnings("UnstableApiUsage")
public final class NativePrimaryLobbyClientGameTest implements FabricClientGameTest {
    private static final String ID = "native-primary-lobby";
    private static final MapElement.Label EDITED_LABEL =
        new MapElement.Label("archive-arrival", new MapPoint(100, 100), "Archive arrival", 0xFFFFFFFF);
    private static final int TIMEOUT = 1_200;

    @Override public void runTest(ClientGameTestContext test) {
        try {
            verify(test);
        } catch (IOException failure) {
            throw new AssertionError("Could not prepare the native primary lobby fixture", failure);
        }
    }

    private static void verify(ClientGameTestContext test) throws IOException {
        Path selection = ServerStorageServices.paths(null).worldConfigPath().resolveSibling("lobby-selection.json");
        byte[] priorSelection = Files.exists(selection) ? Files.readAllBytes(selection) : null;
        Path storage = Files.createTempDirectory("veiled-native-primary-lobby");
        String previous = System.setProperty("veiled.storageRoot", storage.toString());
        try {
            Files.deleteIfExists(selection);
            TestWorldSave save;
            LobbyRelease release;
            try (var authoring = test.worldBuilder().create()) {
                var server = runAsOperator(test, authoring.getServer(), (minecraft, player) ->
                    ServerRuntime.get(minecraft).mapOperations().createLobbyEditor(player, ID, 6));
                test.waitFor(client -> {
                    var view = ClientMapEditorState.view();
                    return view != null && client.level != null && client.level.dimension().identifier().toString().equals(view.levelId());
                }, TIMEOUT);
                PathEditorClientFixtures.saveDraftAndExit(test, server, TIMEOUT);
                seedCartography(server);
                save = authoring.getWorldSave();
            }
            try (var authoring = save.open()) {
                var server = runAsOperator(test, authoring.getServer(), (minecraft, player) ->
                    ServerRuntime.get(minecraft).mapOperations().openMapEditor(player, ID));
                waitForSource(test);
                authorCartography(test);
                authorPath(test, server);

                await(test, server.computeOnServer(minecraft -> ServerRuntime.get(minecraft).mapOperations()
                    .saveAndExitMapEditor(minecraft.getPlayerList().getPlayers().getFirst())));
                var sealed = await(test, server.computeOnServer(minecraft -> {
                    var manager = ServerRuntime.get(minecraft);
                    return manager.lobbyReleaseAdministration().sealLobbyRelease(ID, manager.maps().require(ID).revision(), ID);
                }));
                if (!(sealed instanceof net.methanium.veiled.infrastructure.persistence.DurableWriteResult.Committed<?> committed)
                        || !(committed.value() instanceof net.methanium.veiled.server.lobby.LobbyReleaseCodec.Document document)) {
                    throw new AssertionError("The native lobby release did not seal: " + sealed);
                }
                release = document.release();
                if (document.encodedLength() >= 64 * 1024 || release.definition().hasCartography()
                        || release.cartographyArchive() == null || release.cartographyArchive().bytes() <= CartographyLimits.DOCUMENT_BYTES) {
                    throw new AssertionError("The sealed lobby did not keep its large cartography outside the manifest");
                }
                net.methanium.veiled.Veiled.LOGGER.info("Native lobby GameTest sealed {} manifest bytes and {} cartography archive bytes",
                    document.encodedLength(), release.cartographyArchive().bytes());
                var selected = await(test, server.computeOnServer(minecraft ->
                    ServerRuntime.get(minecraft).lobbyReleaseAdministration().selectLobbyRelease(ID)));
                if (!(selected instanceof net.methanium.veiled.infrastructure.persistence.DurableWriteResult.Committed<?>)) {
                    throw new AssertionError("The native lobby release was not selected: " + selected);
                }
            }

            var map = release.definition();
            var local = new net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore(storage.resolve("worlds/acoustics"));
            if (local.exists(map.worldTemplateId(), map.artifactRevision())) {
                throw new AssertionError("The native lobby was published to the legacy acoustic store");
            }
            PrimaryLobbyOwnership.enrollOffline(save.getSaveDirectory());
            verifyInstalled(test, save, release);
            verifyInstalled(test, save, release);
        } finally {
            if (previous == null) System.clearProperty("veiled.storageRoot");
            else System.setProperty("veiled.storageRoot", previous);
            try {
                if (priorSelection == null) Files.deleteIfExists(selection);
                else Files.write(selection, priorSelection);
            } finally {
                FileTreeOps.deleteTree(storage);
            }
        }
    }

    private static TestServerContext runAsOperator(ClientGameTestContext test, TestServerContext server,
            BiConsumer<MinecraftServer, ServerPlayer> action) {
        test.waitFor(client -> client.player != null, TIMEOUT);
        PathEditorClientFixtures.runAsOperator(server, action);
        return server;
    }

    private static void seedCartography(TestServerContext server) throws IOException {
        var maps = server.computeOnServer(minecraft -> ServerRuntime.get(minecraft).maps());
        var current = maps.getEditable(ID);
        var draft = MapDraft.from(current);
        int[] pixels = new int[PixelTile.CELLS];
        for (int cell = 0; cell < pixels.length; cell++) pixels[cell] = cell % 2 == 0 ? 0xFFA0513A : 0xFFD0B480;
        var tiles = new ArrayList<PixelTile>();
        for (int y = 0; y < 33; y++) for (int x = 0; x < 64; x++) tiles.add(PixelTile.encode(x, y, pixels));
        var base64Bytes = tiles.stream().mapToLong(tile -> 4L * Math.ceilDiv(tile.encodedBytes(), 3)).sum();
        if (base64Bytes <= LobbyReleaseCodec.MAX_BYTES) throw new AssertionError("The fixture fits the old inline release budget");

        var page = new MapPage("base", "Primary lobby archive", 2048, 2048, new MapProjection(0, 0, 0, 0, 1, 1),
            new MapDrawing(new PixelLayer(tiles), List.of()), List.of(), List.of());
        draft.setCartography(new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page)));
        var persisted = maps.persistDefinition(draft.build(current.revision() + 1).withArtifactRevision(current.artifactRevision()), true);
        server.runOnServer(minecraft -> maps.installPersisted(persisted));
    }

    private static void authorPath(ClientGameTestContext test, TestServerContext server) {
        var spawn = server.computeOnServer(minecraft -> ServerRuntime.get(minecraft).maps().getEditable(ID).daySpawn());
        var feet = BlockPos.containing(spawn.x(), spawn.y(), spawn.z());
        server.runOnServer(minecraft -> {
            var player = minecraft.getPlayerList().getPlayers().getFirst();
            for (var floor : BlockPos.betweenClosed(feet.offset(-4, -1, -4), feet.offset(4, -1, 4))) {
                player.level().setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
                player.level().setBlockAndUpdate(floor.above(), Blocks.AIR.defaultBlockState());
                player.level().setBlockAndUpdate(floor.above(2), Blocks.AIR.defaultBlockState());
            }
            MapWorldValidator.requireSafeStanding(player.level(), spawn);
            MinecraftPlayerAdapter.teleport(player, player.level(), spawn);
        });
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        createPoint(test, first, feet);
        createPoint(test, second, feet.east(2));
        PathEditorClientFixtures.connectForward(test, first, second, TIMEOUT);
    }

    private static void waitForSource(ClientGameTestContext test) {
        test.waitFor(client -> {
            var view = ClientMapEditorState.view();
            return view != null && view.pathSource().windowed() && client.level != null
                && client.level.dimension().identifier().toString().equals(view.levelId()) && ClientPathSource.source(view) != null;
        }, TIMEOUT);
    }

    private static void authorCartography(ClientGameTestContext test) {
        test.runOnClient(client -> client.gui.setScreen(ClientMapEditorState.cartographyPanel(client.gui.screen())));
        test.waitFor(client -> ClientMapEditorState.cartographyReady() && ClientMapEditorState.cartographyMetadata() != null, TIMEOUT);
        var ticket = test.computeOnClient(client -> CartographyEditClient.trackedSubmit(new MapEditorAction.AddMapElement("base", EDITED_LABEL)));
        if (ticket == null) throw new AssertionError("The client did not submit the cartography edit");
        test.waitFor(client -> CartographyEditClient.status(ticket) == CartographyEditClient.SubmissionStatus.ACCEPTED
            && ClientMapEditorState.view().draftRevision() > ticket.baseRevision(), TIMEOUT);
        test.takeScreenshot("large-cartography-draft-accepted");
        test.runOnClient(client -> client.gui.setScreen(null));
    }

    private static void createPoint(ClientGameTestContext test, UUID id, BlockPos feet) {
        test.runOnClient(client -> PathEditorTool.submit(new MapEditorAction.CreatePathPoint(
            id, feet.getX() + .5, feet.getY(), feet.getZ() + .5)));
        test.waitFor(client -> {
            var source = ClientPathSource.source(ClientMapEditorState.view());
            return source != null && source.points().stream().anyMatch(row -> row.id().equals(id)) && !PathEditorTool.editPending();
        }, TIMEOUT);
    }

    private static void verifyInstalled(ClientGameTestContext test, TestWorldSave save, LobbyRelease release) {
        try (var world = save.open()) {
            test.waitFor(client -> {
                var context = ClientSpatialState.context();
                return context != null && context.kind() == SpatialContextKind.PUBLIC_LOBBY && context.mapId().equals(ID);
            }, TIMEOUT);
            world.getServer().waitFor(server -> ServerRuntime.get(server).maps().sourcePublication(ID).isPresent(), TIMEOUT);
            world.getServer().runOnServer(server -> {
                var installed = PrimaryLobbyBootstrap.find(server).installed();
                var manager = ServerRuntime.get(server);
                var published = manager.maps().sourcePublication(ID).orElseThrow();
                var page = published.definition().cartography().page("base");
                if (!page.drawing().elements().contains(EDITED_LABEL)) {
                    throw new AssertionError("The label edit did not survive publication and reopen");
                }
                var runtime = manager.publicLobby().readyLobby().orElseThrow();
                var navigation = runtime.prepared().navigation();
                boolean navigationInInventory = false;
                try (var inventory = installed.assets().inventory(new IoCancellation())) {
                    for (var artifact = inventory.next(); artifact != null; artifact = inventory.next()) {
                        navigationInInventory |= artifact.sha256().equals(navigation.hash())
                            && artifact.length() == navigation.metadata().encodedBytes();
                    }
                } catch (IOException failure) {
                    throw new AssertionError("Could not read the installed lobby inventory", failure);
                }
                if (release.format() != LobbyRelease.FORMAT || !release.hasPinnedNavigation()
                        || !release.publicationId().equals(published.operationId()) || !release.equals(installed.release())
                        || runtime.prepared().world().level() != server.overworld() || !navigation.hasPaths()
                        || navigation.metadata().formatVersion() != PagedNavigationFile.FORMAT_VERSION
                        || !navigationInInventory) {
                    throw new AssertionError("The primary Overworld did not admit players with the sealed native navigation");
                }
            });
            verifyArchivedTile(test);
        }
    }

    private static void verifyArchivedTile(ClientGameTestContext test) {
        test.waitFor(client -> client.level != null
            && ClientLiveCartographyState.viewable(client.level.dimension().identifier().toString()), TIMEOUT);
        var address = new RasterPageAddress(63, 32, 0);
        var viewport = test.computeOnClient(client -> {
            var page = ClientLiveCartographyState.book().page("base");
            if (!page.drawing().pixels().tiles().isEmpty()) throw new AssertionError("The live metadata root contains raster data");
            var view = ClientLiveCartographyState.openViewport(() -> {});
            view.update(page, new MapCanvasTransform(0, 0, 1, -address.x() * PixelTile.SIZE, -address.y() * PixelTile.SIZE),
                new UiRect(0, 0, PixelTile.SIZE, PixelTile.SIZE));
            return view;
        });
        try {
            test.waitFor(client -> {
                viewport.tick();
                var tile = viewport.tile(address);
                return tile != null && tile.decode()[0] == 0xFFA0513A;
            }, TIMEOUT);
            net.methanium.veiled.Veiled.LOGGER.info("Native lobby GameTest read its retained cartography tile at {}, {}",
                address.x(), address.y());
        } finally {
            test.runOnClient(client -> ClientLiveCartographyState.closeViewport(viewport));
        }
    }

    private static <T> T await(ClientGameTestContext test, CompletableFuture<T> future) {
        test.waitFor(client -> future.isDone(), TIMEOUT);
        return future.join();
    }
}
