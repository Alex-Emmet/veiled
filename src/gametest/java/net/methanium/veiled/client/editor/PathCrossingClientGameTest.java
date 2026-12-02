package net.methanium.veiled.client.editor;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.editor.navigation.ClientPathSource;
import net.methanium.veiled.client.editor.navigation.PathEditorTool;
import net.methanium.veiled.fixtures.PathEditorClientFixtures;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.PathSourceRepository.Cell;
import net.methanium.veiled.map.persistence.PathSourceRepository.Change;
import net.methanium.veiled.map.persistence.PathSourceRepository.Confirmed;
import net.methanium.veiled.map.persistence.PathSourceRepository.Edit;
import net.methanium.veiled.map.persistence.PathSourceRepository.Link;
import net.methanium.veiled.map.persistence.PathSourceRepository.Point;
import net.methanium.veiled.map.persistence.PathSourceRepository.Put;
import net.methanium.veiled.network.payload.cartography.PathEditProtocol.Ack;
import net.methanium.veiled.network.payload.cartography.PathEditProtocol.Status;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class PathCrossingClientGameTest implements FabricClientGameTest {
    private static final String MAP = "dense_crossings_" + UUID.randomUUID().toString().substring(0, 8);
    private static final int TIMEOUT = 1200;

    @Override
    public void runTest(ClientGameTestContext context) {
        var save = prepareMap(context);
        var linkIds = IntStream.range(0, 16).mapToObj(i -> new UUID(1, i + 1)).toList();
        int pageSize = PathSourceWindowProtocol.LINKS_PER_QUERY;
        var firstPage = Set.copyOf(linkIds.subList(0, pageSize));
        var secondPage = Set.copyOf(linkIds.subList(pageSize, linkIds.size()));
        var removed = linkIds.get(pageSize);
        try (var world = save.open()) {
            var seeded = world.getServer().computeOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                var maps = ServerRuntime.get(server).maps();
                var draft = maps.getDraft(MAP);
                var head = maps.pathSourceHead(MAP).orElseThrow();
                var origin = new Vec3(draft.daySpawn().x(), draft.daySpawn().y(), draft.daySpawn().z());
                var changes = new ArrayList<Change>();
                var crossingCell = Cell.containing(origin.x(), origin.y(), origin.z());
                for (int i = 0; i < linkIds.size(); i++) {
                    var crossing = crossingCenter(origin, i);
                    if (!crossingCell.equals(Cell.containing(crossing.x(), crossing.y(), crossing.z()))) {
                        throw new AssertionError("Crossing left the camera cell: " + crossing);
                    }
                    var from = new PathPoint(UUID.randomUUID(), crossing.x() - 50_000, crossing.y(), crossing.z());
                    var to = new PathPoint(UUID.randomUUID(), crossing.x() + 50_000, crossing.y(), crossing.z());
                    var link = new PathLink(linkIds.get(i), from.id(), to.id(), PathLink.Direction.BOTH);
                    changes.add(new Put(new Point(from)));
                    changes.add(new Put(new Point(to)));
                    changes.add(new Put(new Link(link)));
                }
                return maps.editPathSource(MAP, new Edit(head, UUID.randomUUID(), player.getUUID(), changes),
                    changes.size()).completion();
            });
            context.waitFor(client -> seeded.isDone(), TIMEOUT);
            if (!(seeded.join() instanceof Confirmed result)) throw new AssertionError("H2 edit was unconfirmed");
            var committed = result.outcome().committed().orElseThrow();
            world.getServer().runOnServer(server -> ServerRuntime.get(server).mapOperations()
                .openMapEditor(server.getPlayerList().getPlayers().getFirst(), MAP));
            awaitEditor(context);

            var stand = world.getServer().computeOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                var spawn = ServerRuntime.get(server).maps().getDraft(MAP).daySpawn();
                var feet = BlockPos.containing(spawn.x(), spawn.y(), spawn.z());
                for (int z = -3; z <= 12; z++) {
                    for (int x = -10; x <= 10; x++) {
                        var ground = feet.offset(x, -1, z);
                        var material = z >= 3 && z <= 5
                            ? (z == 4 ? Blocks.SMOOTH_STONE : Blocks.STONE_BRICKS)
                            : Blocks.GRASS_BLOCK;
                        player.level().setBlockAndUpdate(ground, material.defaultBlockState());
                        player.level().setBlockAndUpdate(ground.above(), Blocks.AIR.defaultBlockState());
                        player.level().setBlockAndUpdate(ground.above(2), Blocks.AIR.defaultBlockState());
                    }
                }
                player.teleportTo(spawn.x(), spawn.y(), spawn.z());
                return new Vec3(spawn.x(), spawn.y(), spawn.z());
            });

            context.waitFor(client -> client.player.position().distanceToSqr(stand) < .01, TIMEOUT);
            context.runOnClient(client -> {
                ClientMapEditorState.overlay("day", false);
                client.gui.setScreen(null);
                client.options.setCameraType(CameraType.FIRST_PERSON);
                lookAt(client, stand.add(0, .85, 5));
                PathEditorTool.startEdit(PathEditorTool.Mode.LINK);
            });

            awaitPage(context, committed.ordinal(), firstPage, stand);
            context.takeScreenshot("dense-crossings-first-page");
            context.waitTicks(20);

            scroll(context, 1);
            awaitPage(context, committed.ordinal(), secondPage, stand);
            context.takeScreenshot("dense-crossings-second-page");
            context.waitTicks(20);

            context.runOnClient(client -> lookAt(client, crossingCenter(stand, pageSize).add(0, .02, 0)));
            context.waitFor(client -> PathEditorTool.hint(client).getContents() instanceof TranslatableContents hint
                && hint.getKey().equals("hud.veiled.map_editor.paths.delete_link"), TIMEOUT);
            context.takeScreenshot("dense-crossings-aiming-before-right-click");
            context.waitTicks(20);
            var ack = rightClickCrossing(context, committed.ordinal());
            var afterDelete = secondPage.stream().filter(id -> !id.equals(removed)).collect(Collectors.toUnmodifiableSet());
            awaitPage(context, ack.committed(), afterDelete, stand);
            context.takeScreenshot("dense-crossings-after-delete");
            context.waitTicks(20);

            context.runOnClient(client -> lookAt(client, stand.add(0, .85, 5)));
            scroll(context, -1);
            awaitPage(context, ack.committed(), firstPage, stand);
            context.takeScreenshot("dense-crossings-return-to-first-page");
            context.waitTicks(30);

            PathEditorClientFixtures.saveDraftAndExit(context, world.getServer(), TIMEOUT);
        }
    }

    private static Vec3 crossingCenter(Vec3 origin, int index) {
        return origin.add(0, .06 + index * .11, 3.25 + index * .24);
    }

    private static void lookAt(Minecraft client, Vec3 crossing) {
        var delta = crossing.subtract(client.player.getEyePosition());
        client.player.setYRot((float) Math.toDegrees(Math.atan2(-delta.x(), delta.z())));
        client.player.setXRot((float) -Math.toDegrees(Math.atan2(delta.y(), delta.horizontalDistance())));
    }

    @SuppressWarnings("unchecked")
    private static Ack rightClickCrossing(ClientGameTestContext context, long revision) {
        var received = new AtomicReference<Ack>();
        var session = context.computeOnClient(client -> ClientMapEditorState.view().sessionId());
        var original = (ClientPlayNetworking.PlayPayloadHandler<Ack>) context.computeOnClient(client ->
            ClientPlayNetworking.unregisterGlobalReceiver(Ack.TYPE.id()));
        try {
            context.runOnClient(client -> ClientPlayNetworking.registerGlobalReceiver(Ack.TYPE, (ack, network) -> {
                original.receive(ack, network);
                received.set(ack);
            }));
            context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
            context.waitFor(client -> received.get() != null, TIMEOUT);
            var ack = received.get();
            if (ack.status() != Status.APPLIED || !session.equals(ack.session())
                    || ack.expected() != revision || ack.committed() != revision + 1) {
                throw new AssertionError("Unexpected crossing deletion acknowledgement: " + ack);
            }
            return ack;
        } finally {
            context.runOnClient(client -> {
                ClientPlayNetworking.unregisterGlobalReceiver(Ack.TYPE.id());
                ClientPlayNetworking.registerGlobalReceiver(Ack.TYPE, original);
            });
        }
    }

    private static void scroll(ClientGameTestContext context, double amount) {
        var input = context.getInput();
        input.holdControl();
        try {
            input.scroll(amount);
        } finally {
            input.releaseControl();
        }
    }

    private static void awaitPage(ClientGameTestContext context, long revision, Set<UUID> expected, Vec3 stand) {
        context.waitFor(client -> {
            var view = ClientMapEditorState.view();
            var source = ClientPathSource.source(view);
            return PathEditorTool.active(client) && !PathEditorTool.editPending()
                && view.pathSource().windowed() && view.pathSource().repositoryRevision() == revision
                && source != null && source.links().size() == expected.size()
                && source.links().stream().map(PathLink::id).allMatch(expected::contains);
        }, TIMEOUT * 2);
        var points = context.computeOnClient(client -> ClientPathSource.source(ClientMapEditorState.view()).points());
        if (points.size() != expected.size() * 2 || points.stream().anyMatch(point -> Math.abs(point.x() - stand.x()) < 49_999)) {
            throw new AssertionError("Expected two distant endpoints per crossing");
        }
    }

    private static TestWorldSave prepareMap(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            context.waitFor(client -> client.player != null);
            PathEditorClientFixtures.createMapEditor(world.getServer(), MAP, 16);
            awaitEditor(context);
            context.runOnClient(client -> MapEditorTools.send(new MapEditorAction.Place(EditorTarget.daySpawn())));
            context.waitFor(client -> ClientMapEditorState.view().daySpawn() != null, TIMEOUT);
            PathEditorClientFixtures.saveDraftAndExit(context, world.getServer(), TIMEOUT);
            return world.getWorldSave();
        }
    }

    private static void awaitEditor(ClientGameTestContext context) {
        context.waitFor(client -> {
            var view = ClientMapEditorState.view();
            return view != null && client.level != null
                && client.level.dimension().identifier().toString().equals(view.levelId());
        }, TIMEOUT);
    }
}
