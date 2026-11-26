package net.methanium.veiled.client.editor;

import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.editor.navigation.ClientPathSource;
import net.methanium.veiled.client.editor.navigation.PathEditorTool;
import net.methanium.veiled.fixtures.PathEditorClientFixtures;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.network.payload.cartography.MapEditorActionPayload;
import net.methanium.veiled.network.payload.cartography.PathEditProtocol.Ack;
import net.methanium.veiled.network.payload.cartography.PathEditProtocol.Request;
import net.methanium.veiled.network.payload.cartography.PathEditProtocol.Status;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

@SuppressWarnings("UnstableApiUsage")
public final class DurablePathEditorClientGameTest implements FabricClientGameTest {
    private static final String MAP = "selected_path_test";
    private static final int TIMEOUT = 600;

    @Override
    public void runTest(ClientGameTestContext test) {
        try {
            verify(test);
        } catch (Exception failure) {
            throw new AssertionError("Selected path editor proof failed", failure);
        }
    }

    @SuppressWarnings("unchecked")
    private static void verify(ClientGameTestContext test) throws Exception {
        var storage = Files.createTempDirectory("veiled-path-editor");
        String previousStorage = System.setProperty("veiled.storageRoot", storage.toString());
        var original = (ClientPlayNetworking.PlayPayloadHandler<Ack>) test.computeOnClient(client ->
            ClientPlayNetworking.unregisterGlobalReceiver(Ack.TYPE.id()));
        var dropped = new AtomicReference<Ack>();
        var received = new AtomicReference<Ack>();
        var drop = new AtomicBoolean();
        try {
            test.runOnClient(client -> ClientPlayNetworking.registerGlobalReceiver(Ack.TYPE, (ack, context) -> {
                if (drop.get()) {
                    dropped.set(ack);
                    return;
                }
                received.set(ack);
                original.receive(ack, context);
            }));
            var save = prepareMap(test);
            if (Files.exists(storage.resolve("maps").resolve(MAP))) {
                throw new AssertionError("The selected draft wrote legacy metadata");
            }

            var first = UUID.randomUUID();
            var second = UUID.randomUUID();
            try (var world = save.open()) {
                world.getServer().runOnServer(server -> {
                    var player = server.getPlayerList().getPlayers().getFirst();
                    var manager = ServerRuntime.get(server);
                    if (manager.maps().pathSourceHead(MAP).isEmpty()) throw new AssertionError("Missing selected draft after restart");
                    manager.mapOperations().openMapEditor(player, MAP);
                });
                awaitSource(test, -1);
                var origin = world.getServer().computeOnServer(server -> {
                    var player = server.getPlayerList().getPlayers().getFirst();
                    var stand = player.blockPosition();
                    for (int x = 0; x < 3; x++) {
                        var feet = stand.east(x);
                        player.level().setBlockAndUpdate(feet.below(), Blocks.STONE.defaultBlockState());
                        player.level().setBlockAndUpdate(feet, Blocks.AIR.defaultBlockState());
                        player.level().setBlockAndUpdate(feet.above(), Blocks.AIR.defaultBlockState());
                    }
                    return stand;
                });

                create(test, first, origin);
                test.waitFor(client -> pointPresent(first) && !PathEditorTool.editPending(), TIMEOUT);
                if (received.get() == null || received.get().status() != Status.APPLIED) throw new AssertionError("Missing live draft receipt");

                drop.set(true);
                create(test, second, origin.east(2));
                test.waitFor(client -> dropped.get() != null && pointPresent(second) && PathEditorTool.editPending(), TIMEOUT);
                if (dropped.get().status() != Status.APPLIED) throw new AssertionError("Second edit did not commit");
            }

            drop.set(false);
            received.set(null);
            try (var world = save.open()) {
                world.getServer().runOnServer(server -> ServerRuntime.get(server).mapOperations()
                    .openMapEditor(server.getPlayerList().getPlayers().getFirst(), MAP));
                var committed = dropped.get();
                awaitSource(test, committed.committed());
                test.waitFor(client -> received.get() != null && received.get().operation().equals(committed.operation())
                    && !PathEditorTool.editPending(), TIMEOUT);
                var replayed = received.get();
                if (replayed.status() != Status.APPLIED || replayed.committed() != committed.committed()
                        || replayed.session().equals(committed.session()) || !test.computeOnClient(client -> pointPresent(second))) {
                    throw new AssertionError("Reconnect did not recover the original durable receipt");
                }

                verifyRejected(test, received, committed.session(), committed.committed(), first, Status.STALE_SESSION);
                verifyRejected(test, received, replayed.session(), committed.expected(), first, Status.HEAD_CONFLICT);
                if (test.computeOnClient(client -> ClientMapEditorState.view().pathSource().repositoryRevision()) != committed.committed()) {
                    throw new AssertionError("Rejected edits changed the selected source head");
                }
                PathEditorClientFixtures.connectForward(test, first, second, TIMEOUT);
                test.runOnClient(client -> PathEditorTool.submit(new MapEditorAction.DeletePathPoint(second)));
                test.waitFor(client -> {
                    var source = ClientPathSource.source(ClientMapEditorState.view());
                    return source != null && !pointPresent(second) && source.links().isEmpty() && !PathEditorTool.editPending();
                }, TIMEOUT);
            }

            if (Files.exists(storage.resolve("maps").resolve(MAP))) {
                throw new AssertionError("The selected path edits wrote legacy metadata");
            }
            if (Files.exists(storage.resolve("worlds/acoustics").resolve(MAP))) {
                throw new AssertionError("The path draft unexpectedly compiled a published acoustic map");
            }
        } finally {
            test.runOnClient(client -> {
                ClientPlayNetworking.unregisterGlobalReceiver(Ack.TYPE.id());
                ClientPlayNetworking.registerGlobalReceiver(Ack.TYPE, original);
            });
            if (previousStorage == null) System.clearProperty("veiled.storageRoot");
            else System.setProperty("veiled.storageRoot", previousStorage);
            FileTreeOps.deleteTree(storage);
        }
    }

    private static TestWorldSave prepareMap(ClientGameTestContext test) {
        try (var world = test.worldBuilder().create()) {
            test.waitFor(client -> client.player != null);
            PathEditorClientFixtures.createMapEditor(world.getServer(), MAP, 12);
            test.waitFor(client -> ClientMapEditorState.view() != null && client.level != null
                && client.level.dimension().identifier().toString().equals(ClientMapEditorState.view().levelId()));
            test.runOnClient(client -> MapEditorTools.send(new MapEditorAction.Place(EditorTarget.daySpawn())));
            test.waitFor(client -> ClientMapEditorState.view().daySpawn() != null);

            PathEditorClientFixtures.saveDraftAndExit(test, world.getServer(), TIMEOUT);
            return world.getWorldSave();
        }
    }

    private static void awaitSource(ClientGameTestContext test, long revision) {
        test.waitFor(client -> {
            var view = ClientMapEditorState.view();
            return view != null && view.pathSource().windowed() && view.pathSource().repositoryRevision() >= revision
                && client.level != null && client.level.dimension().identifier().toString().equals(view.levelId())
                && ClientPathSource.source(view) != null;
        }, TIMEOUT);
    }

    private static void create(ClientGameTestContext test, UUID point, BlockPos feet) {
        test.runOnClient(client -> PathEditorTool.submit(
            new MapEditorAction.CreatePathPoint(point, feet.getX() + .5, feet.getY(), feet.getZ() + .5)));
    }

    private static boolean pointPresent(UUID point) {
        var source = ClientPathSource.source(ClientMapEditorState.view());
        return source != null && source.points().stream().anyMatch(row -> row.id().equals(point));
    }

    private static void verifyRejected(ClientGameTestContext test, AtomicReference<Ack> received, UUID session,
            long revision, UUID point, Status expected) {
        var operation = UUID.randomUUID();
        test.runOnClient(client -> {
            var edit = new MapEditorActionPayload(session, ClientMapEditorState.view().draftRevision(), operation,
                new MapEditorAction.DeletePathPoint(point));
            ClientPlayNetworking.send(new Request(MAP, revision, false, edit));
        });
        test.waitFor(client -> received.get() != null && operation.equals(received.get().operation()), TIMEOUT);
        if (received.get().status() != expected) throw new AssertionError("Expected " + expected + ", got " + received.get());
    }
}
