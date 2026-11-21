package net.methanium.veiled.infrastructure.world.runtime;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.methanium.veiled.client.session.ClientLobbyDestinationState;
import net.methanium.veiled.client.session.ClientLobbyTutorialState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialActionPayload.Action;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialStatusPayload.Status;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.assembly.ServerStorageServices;
import net.methanium.veiled.server.connection.MinecraftPlayerAdapter;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;
import net.methanium.veiled.server.lobby.PublicLobbyConfig;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyBootstrap;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyOwnership;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class PrimaryLobbyClientGameTest implements FabricClientGameTest {
    private static final String RELEASE = "primary-lobby-gametest";
    private static final PositionRegion SPAWN = new PositionRegion(new PositionTarget(
        new PositionAnchor(8.5, 249, 8.5, 35, 6), .1, .2));

    @Override public void runTest(ClientGameTestContext test) {
        Path config = ServerStorageServices.paths(null).worldConfigPath();
        String previousStorage = System.getProperty("veiled.storageRoot");
        try {
            byte[] previousConfig = Files.exists(config) ? Files.readAllBytes(config) : null;
            Path storage = Files.createTempDirectory("veiled-primary-lobby-test");
            try {
                System.setProperty("veiled.storageRoot", storage.toString());
                TestWorldSave save = buildSource(test);
                Path savePath = save.getSaveDirectory();
                sealLobby(savePath, storage);
                resetFirstSpawn(savePath);
                PrimaryLobbyOwnership.enrollOffline(savePath);
                PublicLobbyConfig.select(config, RELEASE);
                try (var world = save.open()) {
                    test.waitFor(client -> {
                        var context = ClientSpatialState.context();
                        return context != null && context.kind() == SpatialContextKind.PUBLIC_LOBBY
                            && context.mapId().equals(RELEASE);
                    });
                    var playerId = test.computeOnClient(client -> client.player.getUUID());
                    world.getServer().runOnServer(server -> {
                        var bootstrap = PrimaryLobbyBootstrap.find(server);
                        var overworld = server.overworld();
                        var runtime = ServerRuntime.get(server).publicLobby().readyLobby().orElseThrow();
                        var player = server.getPlayerList().getPlayer(playerId);
                        if (bootstrap == null || !bootstrap.installed().release().releaseId().equals(RELEASE))
                            throw new AssertionError("The lobby was not installed by startup");
                        if (runtime.prepared().world().level() != overworld || !runtime.contains(player))
                            throw new AssertionError("The fresh player did not join the primary lobby");
                        if (!SPAWN.target().contains(player.getX(), player.getY(), player.getZ())
                                || !overworld.getRespawnData().pos().equals(BlockPos.containing(SPAWN.x(), SPAWN.y(), SPAWN.z()))
                                || !overworld.getRespawnData().dimension().equals(Level.OVERWORLD)
                                || !server.getWorldData().overworldData().isInitialized()) {
                            throw new AssertionError("The installed lobby did not govern first spawn");
                        }
                        var acoustic = runtime.prepared().acoustics();
                        runtime.tick();
                        if (!acoustic.cacheDiagnostics().endsWith("chunkProbes=1, chunkSnapshots=1"))
                            throw new AssertionError("The primary lobby should reuse its bootstrapped chunk membership");
                        var chunk = overworld.getChunkSource().getChunkNow(0, 0);
                        var inaccessible = net.minecraft.server.level.FullChunkStatus.INACCESSIBLE;
                        var full = net.minecraft.server.level.FullChunkStatus.FULL;
                        var status = net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents.FULL_CHUNK_STATUS_CHANGE.invoker();
                        status.onFullChunkStatusChange(overworld, chunk, full, inaccessible);
                        runtime.tick();
                        if (!acoustic.cacheDiagnostics().endsWith("chunkProbes=1, chunkSnapshots=2"))
                            throw new AssertionError("The primary lobby should exclude a demoted chunk without probing it");
                        status.onFullChunkStatusChange(overworld, chunk, inaccessible, full);
                        runtime.tick();
                        if (!acoustic.cacheDiagnostics().endsWith("chunkProbes=2, chunkSnapshots=3"))
                            throw new AssertionError("The primary lobby should check the promoted chunk before restoring it");
                        for (var level : server.getAllLevels()) {
                            if (RuntimeDimensionIds.isRuntime(level))
                                throw new AssertionError("Primary lobby allocated a disposable world");
                        }
                    });
                    test.waitFor(client -> net.methanium.veiled.client.boundary.ClientBoundaryState.installed().stream()
                        .anyMatch(boundary -> boundary.plan().volumes().stream()
                            .anyMatch(volume -> volume.source().reason() == net.methanium.veiled.position.boundary.BoundaryReason.MAP)));
                    world.getServer().runOnServer(server -> {
                        var manager = ServerRuntime.get(server);
                        var player = server.getPlayerList().getPlayer(playerId);
                        var plan = manager.boundaries().collisionPlan(player);
                        player.move(net.minecraft.world.entity.MoverType.PLAYER, new Vec3(3, 0, 0));
                        if (!player.horizontalCollision || !plan.contains(
                                net.methanium.veiled.server.spatial.ServerBoundaryCollision.body(player.getBoundingBox())))
                            throw new AssertionError("The primary lobby boundary did not stop a moving occupant");
                        MinecraftPlayerAdapter.teleport(player, server.overworld(), SPAWN);
                    });
                    test.waitFor(client -> ClientLobbyDestinationState.destinations().stream()
                        .anyMatch(destination -> destination.id().equals("arrival")));
                    test.runOnClient(client -> ClientLobbyDestinationState.select("arrival"));
                    test.waitFor(client -> {
                        var target = ClientSpatialState.target();
                        return target != null && target.targetId().equals("arrival");
                    });
                    test.waitFor(client -> ClientLobbyTutorialState.status() == Status.AVAILABLE);
                    tutorialAction(test, Action.START, Status.ACTIVE);
                    world.getServer().runOnServer(server -> {
                        var manager = ServerRuntime.get(server);
                        if (manager.eligibleForNextMatch(playerId)) throw new AssertionError("An active tutorial admitted the player");
                        manager.scenes().requestLobby(server.getPlayerList().getPlayer(playerId));
                    });
                    test.waitFor(client -> ClientLobbyTutorialState.status() == Status.RESUMABLE);
                    tutorialAction(test, Action.RESUME, Status.ACTIVE);
                    tutorialAction(test, Action.PAUSE, Status.PAUSED);
                    world.getServer().runOnServer(server -> {
                        if (ServerRuntime.get(server).eligibleForNextMatch(playerId))
                            throw new AssertionError("A paused tutorial admitted the player");
                    });
                    tutorialAction(test, Action.RESUME, Status.ACTIVE);
                    var outside = new PositionRegion(SPAWN.x() + .5, SPAWN.y(), SPAWN.z(), SPAWN.yaw(), SPAWN.pitch(), .1);
                    world.getServer().runOnServer(server ->
                        MinecraftPlayerAdapter.teleport(server.getPlayerList().getPlayer(playerId), server.overworld(), outside));
                    test.waitTicks(3);
                    world.getServer().runOnServer(server ->
                        MinecraftPlayerAdapter.teleport(server.getPlayerList().getPlayer(playerId), server.overworld(), SPAWN));
                    test.waitFor(client -> ClientLobbyTutorialState.status() == Status.COMPLETED);
                    world.getServer().runOnServer(server -> {
                        if (!ServerRuntime.get(server).eligibleForNextMatch(playerId))
                            throw new AssertionError("The completed tutorial still blocked admission");
                    });
                }
            } finally {
                if (previousStorage == null) System.clearProperty("veiled.storageRoot");
                else System.setProperty("veiled.storageRoot", previousStorage);
                if (previousConfig == null) Files.deleteIfExists(config);
                else Files.write(config, previousConfig);
                FileTreeOps.deleteTree(storage);
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Could not create the primary lobby test fixture", failure);
        }
    }

    private static void tutorialAction(ClientGameTestContext test, Action action, Status expected) {
        test.runOnClient(client -> ClientLobbyTutorialState.request(action));
        test.waitFor(client -> ClientLobbyTutorialState.status() == expected);
    }

    private static TestWorldSave buildSource(ClientGameTestContext test) {
        try (var source = test.worldBuilder().setUseConsistentSettings(false).adjustSettings(settings -> settings.setSeed("1")).create()) {
            source.getServer().runOnServer(server -> {
                var level = server.overworld();
                for (var pos : BlockPos.betweenClosed(4, 248, 4, 12, 248, 12))
                    level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            });
            source.getServer().runCommand("save-all flush");
            return source.getWorldSave();
        }
    }

    private static void sealLobby(Path save, Path storage) throws IOException {
        Path worldRoot = storage.resolve("worlds");
        Path dimension = storage.resolve("source-dimension");
        Files.createDirectories(dimension.resolve("region"));
        var primary = DimensionType.getStorageFolder(Level.OVERWORLD, save);
        Files.copy(primary.resolve("region/r.0.0.mca"), dimension.resolve("region/r.0.0.mca"));
        var templates = new WorldTemplateStore(worldRoot.resolve("templates"));
        templates.publish(RELEASE, 1, dimension, "minecraft:overworld");
        templates.matchVariants().publish(RELEASE, 1, dimension, "minecraft:overworld");
        var grid = new AcousticGrid(6, 10, 248, 251, 6, 10);
        var graph = new NavigationGraph(1, NavigationGraph.STANDARD_PLAYER,
            List.of(new NavigationNode(0, new Vec3(SPAWN.x(), SPAWN.y(), SPAWN.z()))), List.of(List.of()), List.of());
        var topology = new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid), List.of(), List.of())
            .withNavigation(graph).requiringMatchTemplate();
        var acoustics = new AcousticArtifactStore(worldRoot.resolve("acoustics"));
        acoustics.navigationArtifacts().save(RELEASE, 1, graph);
        acoustics.save(RELEASE, 1, topology);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, RELEASE, "Primary lobby", RELEASE,
            new CircularPlayArea(8, 8, 2), new VerticalPlayBounds(248, 251), SPAWN, List.of(), List.of(),
            GameConfigs.standard(), 1, null, null, 1, MapKind.LOBBY,
            new SpatialMetadata(List.of(new NamedLocation("arrival", "veiled.tutorial.status.active", SPAWN)), List.of()));
        new LobbyReleaseStore(storage.resolve("lobby-releases"), worldRoot, templates, acoustics, new SpatialArtifactPins()).seal(RELEASE, map);
    }

    private static void resetFirstSpawn(Path save) throws IOException {
        var levelDat = save.resolve(LevelResource.LEVEL_DATA_FILE.id());
        var tag = NbtIo.readCompressed(levelDat, NbtAccounter.unlimitedHeap());
        var data = tag.getCompound("Data").orElseThrow();
        data.remove("Player");
        data.putBoolean("initialized", false);
        NbtIo.writeCompressed(tag, levelDat);
        FileTreeOps.deleteTree(save.resolve(LevelResource.PLAYER_DATA_DIR.id()));
    }
}
