package net.methanium.veiled.infrastructure.world.runtime;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.methanium.veiled.client.session.ClientLobbyDestinationState;
import net.methanium.veiled.client.session.ClientLobbyTutorialState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.client.screen.book.workspace.BookAndLetterClientGameTest;
import net.methanium.veiled.client.screen.book.workspace.BookAndLetterScreen;
import net.methanium.veiled.client.screen.book.workspace.BookAndLettersPanel;
import net.methanium.veiled.client.screen.setup.room.LobbyStatusScreen;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.persistence.DedicatedWaitingConfigStore;
import net.methanium.veiled.connection.JoinState;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot;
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
import net.methanium.veiled.network.view.setup.room.LobbyPresence;
import net.methanium.veiled.network.view.setup.room.LobbyStatusView;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.assembly.ServerStorageServices;
import net.methanium.veiled.server.connection.MinecraftPlayerAdapter;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyBootstrap;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyOwnership;
import net.methanium.veiled.server.spatial.VoiceRoutingRegistry;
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
    private static final PositionRegion OUTSIDE_ARRIVAL =
        new PositionRegion(SPAWN.x() + .5, SPAWN.y(), SPAWN.z(), SPAWN.yaw(), SPAWN.pitch(), .1);

    @Override public void runTest(ClientGameTestContext test) {
        Path config = ServerStorageServices.paths(null).worldConfigPath();
        Path waiting = config.resolveSibling("waiting.json");
        Path selection = config.resolveSibling("lobby-selection.json");
        String previousStorage = System.getProperty("veiled.storageRoot");
        try {
            byte[] previousConfig = Files.exists(config) ? Files.readAllBytes(config) : null;
            byte[] previousSelection = Files.exists(selection) ? Files.readAllBytes(selection) : null;
            byte[] previousWaiting = Files.exists(waiting) ? Files.readAllBytes(waiting) : null;
            Path storage = Files.createTempDirectory("veiled-primary-lobby-test");
            try {
                System.setProperty("veiled.storageRoot", storage.toString());
                Files.createDirectories(config.getParent());
                Files.writeString(config, "publicLobby.enabled=malformed\n");
                Files.writeString(selection, "{\"schema\":999}");
                TestWorldSave save = buildSource(test);
                Files.delete(selection);
                Path savePath = save.getSaveDirectory();
                Files.writeString(config, "publicLobby.enabled=false\n");
                try (var authoring = save.open()) {
                    var host = authoring.getServer().computeOnServer(Minecraft263PrimaryLobbyAdapter::captureHostContract);
                    var content = authoring.getServer().computeOnServer(
                        net.methanium.veiled.server.lobby.content.HostContentSnapshot::capture);
                    sealLobby(savePath, storage, host, content);
                    var selectionWrite = authoring.getServer().computeOnServer(server ->
                        ServerRuntime.get(server).lobbyReleaseAdministration().selectLobbyRelease(RELEASE));
                    await(test, selectionWrite);
                    if (!(selectionWrite.join() instanceof net.methanium.veiled.infrastructure.persistence.DurableWriteResult.Committed<?>)) {
                        throw new AssertionError("Selecting the sealed release from the authoring world did not commit");
                    }
                }
                resetFirstSpawn(savePath);
                PrimaryLobbyOwnership.enrollOffline(savePath);
                UUID playerId;
                try (var world = save.open()) {
                    test.waitFor(client -> {
                        var context = ClientSpatialState.context();
                        return context != null && context.kind() == SpatialContextKind.PUBLIC_LOBBY
                            && context.mapId().equals(RELEASE);
                    });
                    playerId = test.computeOnClient(client -> client.player.getUUID());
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
                        var navigation = runtime.prepared().navigation().metadata();
                        if (navigation.artifactRevision() != runtime.release().definition().artifactRevision()
                                || runtime.release().artifacts().stream().noneMatch(artifact -> artifact.sha256().equals(navigation.contentHash())
                                    && artifact.length() == navigation.encodedBytes())) {
                            throw new AssertionError("The admitted lobby did not retain its published navigation source");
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
                    long promotedSequence = world.getServer().computeOnServer(server -> {
                        var manager = ServerRuntime.get(server);
                        var player = server.getPlayerList().getPlayer(playerId);
                        long sequence = manager.spatialContexts().current(player).contextSequence();
                        manager.scenes().requestLobby(player);
                        var recovery = manager.spatialContexts().current(player);
                        if (recovery.context().orElseThrow().kind() != SpatialContextKind.LOBBY_RECOVERY
                                || recovery.contextSequence() <= sequence || manager.boundaries().collisionPlan(player) == null)
                            throw new AssertionError("Pending lobby return had no synchronous recovery boundary");
                        var voice = VoiceRoutingRegistry.forServer(server).snapshot().connections().get(player);
                        if (voice == null || voice.status() != SpatialVoiceSnapshot.Status.TRANSITIONING || voice.contextId() != null)
                            throw new AssertionError("Recovery attached an acoustic context");
                        player.move(net.minecraft.world.entity.MoverType.PLAYER, new Vec3(3, 0, 0));
                        if (!player.horizontalCollision) throw new AssertionError("Recovery did not contain horizontal movement");
                        manager.scenes().tick();
                        var ready = manager.spatialContexts().current(player);
                        if (ready.context().orElseThrow().kind() != SpatialContextKind.PUBLIC_LOBBY
                                || ready.contextSequence() <= recovery.contextSequence())
                            throw new AssertionError("Promotion did not install a new ready context");
                        return ready.contextSequence();
                    });
                    world.getServer().runOnServer(server -> {
                        var player = server.getPlayerList().getPlayer(playerId);
                        var plan = ServerRuntime.get(server).boundaries().collisionPlan(player);
                        player.move(net.minecraft.world.entity.MoverType.PLAYER, new Vec3(3, 0, 0));
                        if (!player.horizontalCollision || !plan.contains(
                                net.methanium.veiled.server.spatial.ServerBoundaryCollision.body(player.getBoundingBox())))
                            throw new AssertionError("The primary lobby boundary did not stop a moving occupant");
                        MinecraftPlayerAdapter.teleport(player, server.overworld(), SPAWN);
                    });
                    test.waitFor(client -> ClientSpatialState.sequence() == promotedSequence && ClientLobbyDestinationState.destinations().stream()
                        .anyMatch(destination -> destination.id().equals("arrival")));
                    test.waitFor(client -> ClientLobbyTutorialState.status() == Status.AVAILABLE);
                    world.getServer().runOnServer(server ->
                        net.methanium.veiled.network.receiver.spatial.LobbyRequestGameTests.obsoleteScopeCannotMutateInstalledLobby(
                            server.getPlayerList().getPlayer(playerId)));
                    test.runOnClient(client -> ClientLobbyDestinationState.select("arrival"));
                    test.waitFor(client -> {
                        var target = ClientSpatialState.target();
                        return target != null && target.targetId().equals("arrival");
                    });
                    test.waitFor(client -> ClientLobbyTutorialState.status() == Status.AVAILABLE);
                    tutorialFromStatus(test);
                    byte[] configuredSelection = Files.readAllBytes(selection);
                    world.getServer().runOnServer(server -> {
                        var manager = ServerRuntime.get(server);
                        try {
                            manager.lobbyReleaseAdministration().changeSelection(new net.methanium.veiled.server.lobby.selection.LobbySelectionChange.Disable());
                            throw new AssertionError("An enrolled save admitted deployment disable");
                        } catch (net.methanium.veiled.server.runtime.VeiledOperationException expected) {
                            if (!expected.getMessage().contains("offline_decommission_required")) throw expected;
                        }
                    });
                    if (!java.util.Arrays.equals(configuredSelection, Files.readAllBytes(selection))) {
                        throw new AssertionError("Rejected disable changed the restart configuration");
                    }
                    var liveRuntime = world.getServer().computeOnServer(server -> ServerRuntime.get(server).publicLobby().readyLobby().orElseThrow());
                    var stability = world.getServer().computeOnServer(server -> ServerRuntime.get(server).lobbyReleaseAdministration()
                        .changeSelection(new net.methanium.veiled.server.lobby.selection.LobbySelectionChange.UpdateStability(45_000)));
                    await(test, stability);
                    world.getServer().runOnServer(server -> {
                        var manager = ServerRuntime.get(server);
                        if (!(stability.join() instanceof net.methanium.veiled.infrastructure.persistence.DurableWriteResult.Committed<?>)
                                || manager.lobbyReleaseAdministration().nextRestart().stabilityMillis() != 45_000
                                || manager.publicLobby().readyLobby().orElse(null) != liveRuntime) {
                            throw new AssertionError("The next-restart stability update changed the live lobby");
                        }
                    });
                    assertEligible(world.getServer().computeOnServer(server -> ServerRuntime.get(server).eligibleForNextMatch(playerId)));
                    world.getServer().runOnServer(server -> {
                        var manager = ServerRuntime.get(server);
                        var player = server.getPlayerList().getPlayer(playerId);
                        manager.tutorials().run(player, Action.START);
                        manager.scenes().requestLobby(player);
                    });
                    test.waitFor(client -> ClientLobbyTutorialState.status() == Status.RESUMABLE);
                    tutorialAction(test, Action.RESUME, Status.COMPLETED);

                    teleport(world.getServer(), playerId, OUTSIDE_ARRIVAL);
                    tutorialAction(test, Action.START, Status.ACTIVE);
                    world.getServer().runOnServer(server -> {
                        var manager = ServerRuntime.get(server);
                        if (manager.eligibleForNextMatch(playerId)) throw new AssertionError("An active tutorial admitted the player");
                    });
                    tutorialAction(test, Action.PAUSE, Status.PAUSED);
                    world.getServer().runOnServer(server -> {
                        if (ServerRuntime.get(server).eligibleForNextMatch(playerId))
                            throw new AssertionError("A paused tutorial admitted the player");
                    });
                    resumeAndAssertStillActive(test, "The introduction advanced while outside the arrival region");
                    teleport(world.getServer(), playerId, SPAWN);
                    test.waitFor(client -> ClientLobbyTutorialState.status() == Status.COMPLETED);
                    assertEligible(world.getServer().computeOnServer(server -> ServerRuntime.get(server).eligibleForNextMatch(playerId)));

                    var invalid = UUID.randomUUID();
                    Files.writeString(storage.resolve("tutorial-progress").resolve(invalid + ".json"), "invalid");
                    var pendingCheck = world.getServer().computeOnServer(server -> {
                        var manager = ServerRuntime.get(server);
                        return manager.connections().setWaitingJoinState(invalid, "InvalidCheckpoint", JoinState.EXPLICIT_YES)
                            .thenRun(() -> {
                                if (manager.startup().checkStart().issues().stream().noneMatch(issue -> issue.code().equals("room.tutorial.pending")))
                                    throw new AssertionError("Startup accepted a reduced roster while the offline checkpoint was pending");
                                manager.configuration().applyPreset("auto_standard", 7);
                            });
                    });
                    await(test, pendingCheck);
                    awaitPresetCommit(test, world.getServer(), 7);
                    for (int i = 0; i < 5; i++) {
                        await(test, world.getServer().computeOnServer(server -> ServerRuntime.get(server).connections()
                            .setWaitingJoinState(UUID.randomUUID(), "Reserved_" + UUID.randomUUID(), JoinState.EXPLICIT_YES)));
                    }
                    test.waitTicks(20);
                    test.runOnClient(LobbyStatusClientChecks::longStatusAndRevokedBrowser);
                    var retiredMap = world.getServer().computeOnServer(server -> {
                        var manager = ServerRuntime.get(server);
                        var check = manager.startup().checkStart();
                        if (check.players().size() != 6 || check.issues().stream().noneMatch(issue -> issue.code().equals("room.tutorial.invalid")))
                            throw new AssertionError("Offline checkpoint verification did not admit the valid reservations and block the invalid one");
                        var roster = manager.configuration().waitingConfig().roster();
                        if (!roster.automaticallyAdapt() || roster.configuration().publicCounts().total() != 7
                                || !persistedWaiting(waiting).roster().equals(roster))
                            throw new AssertionError("Unresolved checkpoint evidence rewrote the automatically adapted preset");

                        var bootstrap = PrimaryLobbyBootstrap.find(server);
                        var lobby = manager.publicLobby();
                        var map = lobby.readyLobby().orElseThrow().release().definition();
                        if (!bootstrap.pins().activelyPinned(map.worldTemplateId(), map.artifactRevision()))
                            throw new AssertionError("The active primary scene did not pin its retained artifacts");

                        lobby.beginShutdown();
                        var voice = VoiceRoutingRegistry.forServer(server).snapshot().endpoint(
                            server.getPlayerList().getPlayer(playerId));
                        if (lobby.readyLobby().isPresent()
                                || voice != null && voice.status() == SpatialVoiceSnapshot.Status.ACTIVE) {
                            throw new AssertionError("Primary scene retirement left admission or voice active");
                        }
                        return map;
                    });
                    var deadline = net.methanium.veiled.server.lifecycle.ShutdownDeadline.after(
                        java.time.Duration.ofSeconds(5), System::nanoTime);
                    world.getServer().waitFor(server -> {
                        var outcome = ServerRuntime.get(server).publicLobby().finishShutdown(deadline);
                        boolean pinned = PrimaryLobbyBootstrap.find(server).pins().activelyPinned(
                            retiredMap.worldTemplateId(), retiredMap.artifactRevision());
                        if (outcome.isSettled() == pinned)
                            throw new AssertionError("Primary scene pin disagrees with drainage outcome: " + outcome);
                        return outcome.isSettled();
                    });
                }
                legacyResume(test, save, storage, playerId);
            } finally {
                if (previousStorage == null) System.clearProperty("veiled.storageRoot");
                else System.setProperty("veiled.storageRoot", previousStorage);
                if (previousConfig == null) Files.deleteIfExists(config);
                else Files.write(config, previousConfig);
                if (previousSelection == null) Files.deleteIfExists(selection);
                else Files.write(selection, previousSelection);
                if (previousWaiting == null) Files.deleteIfExists(waiting);
                else Files.write(waiting, previousWaiting);
                FileTreeOps.deleteTree(storage);
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Could not create the primary lobby test fixture", failure);
        }
    }

    private static WaitingConfig persistedWaiting(Path path) {
        try {
            return new DedicatedWaitingConfigStore(path).open().orElseThrow().value().config();
        } catch (IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }

    private static void legacyResume(ClientGameTestContext test, TestWorldSave save, Path storage, UUID playerId) throws IOException {
        var checkpoint = storage.resolve("tutorial-progress").resolve(playerId + ".json");
        Files.writeString(checkpoint, """
            {"playerId":"%s","tutorialId":"lobby-introduction","contentVersion":"1","disposition":"IN_PROGRESS",
             "completedSteps":[],"checkpointId":"find-arrival"}
            """.formatted(playerId));
        try (var world = save.open()) {
            test.waitFor(client -> ClientLobbyTutorialState.status() == Status.RESUMABLE);
            teleport(world.getServer(), playerId, SPAWN);
            resumeAndAssertStillActive(test, "A version 1 checkpoint accepted presence without an entry");
            teleport(world.getServer(), playerId, OUTSIDE_ARRIVAL);
            test.waitTicks(3);
            teleport(world.getServer(), playerId, SPAWN);
            test.waitFor(client -> ClientLobbyTutorialState.status() == Status.COMPLETED);
        }
    }

    private static void teleport(TestServerContext server, UUID playerId, PositionRegion location) {
        server.runOnServer(value ->
            MinecraftPlayerAdapter.teleport(value.getPlayerList().getPlayer(playerId), value.overworld(), location));
    }

    private static void resumeAndAssertStillActive(ClientGameTestContext test, String failureMessage) {
        tutorialAction(test, Action.RESUME, Status.ACTIVE);
        test.waitTicks(3);
        test.runOnClient(client -> {
            if (ClientLobbyTutorialState.status() != Status.ACTIVE) throw new AssertionError(failureMessage);
        });
    }

    private static void assertEligible(boolean eligible) {
        if (!eligible) throw new AssertionError("The completed tutorial still blocked admission");
    }

    private static void awaitPresetCommit(ClientGameTestContext test, TestServerContext server, int players) {
        for (int i = 0; i < 100; i++) {
            if (server.computeOnServer(value -> ServerRuntime.get(value).configuration().waitingConfig()
                    .roster().configuration().publicCounts().total() == players)) return;
            test.waitTicks(1);
        }
        throw new AssertionError("Fixture preset did not commit");
    }

    private static void await(ClientGameTestContext test, CompletableFuture<?> future) {
        for (int i = 0; i < 100 && !future.isDone(); i++) test.waitTicks(1);
        if (!future.isDone()) throw new AssertionError("Tutorial fixture work did not settle");
        future.join();
    }

    private static void tutorialFromStatus(ClientGameTestContext test) {
        var screen = test.computeOnClient(client -> {
            var context = ClientSpatialState.context();
            var status = new LobbyStatusScreen(client.gui.screen(), () -> {});
            client.gui.setScreen(status);
            scrollTo(status, "veiled.tutorial.action.start");
            var start = visibleButton(status, "veiled.tutorial.action.start");
            if (start == null) throw new AssertionError("Lobby status did not show tutorial start");
            int priorY = start.getY();
            long sequence = ClientSpatialState.sequence();
            ClientLobbyTutorialState.receive(new net.methanium.veiled.network.payload.spatial.LobbyTutorialStatusPayload(
                context.id().value(), sequence, Status.WRITING));
            status.refreshFromView(java.util.Set.of(net.methanium.veiled.client.session.UiDomain.LOBBY_STATUS));
            if (visibleButton(status, "veiled.tutorial.action.start") != null || client.gui.screen() != status) {
                throw new AssertionError("The writing projection left tutorial controls active or closed lobby status");
            }

            ClientLobbyTutorialState.receive(new net.methanium.veiled.network.payload.spatial.LobbyTutorialStatusPayload(
                context.id().value(), sequence, Status.AVAILABLE));
            status.refreshFromView(java.util.Set.of(net.methanium.veiled.client.session.UiDomain.LOBBY_STATUS));
            scrollTo(status, "veiled.tutorial.action.start");
            start = visibleButton(status, "veiled.tutorial.action.start");
            if (start == null || Math.abs(start.getY() - priorY) > 24) {
                throw new AssertionError("Lobby status did not restore tutorial controls near the prior scroll position");
            }
            click(status, start);
            return status;
        });
        test.waitFor(client -> ClientLobbyTutorialState.status() == Status.COMPLETED);
        test.runOnClient(client -> {
            if (client.gui.screen() != screen) throw new AssertionError("Tutorial completion closed the lobby status screen");
            scrollTo(screen, "lobby.veiled.browser.title");
            var browse = visibleButton(screen, "lobby.veiled.browser.title");
            if (browse == null) throw new AssertionError("Lobby release browser is unavailable to the administrator");
            click(screen, browse);
        });
        test.waitFor(client -> client.gui.screen() instanceof net.methanium.veiled.client.screen.setup.room.LobbyReleaseBrowserScreen browser
            && browser.children().stream().filter(net.minecraft.client.gui.components.Button.class::isInstance)
                .map(net.minecraft.client.gui.components.Button.class::cast)
                .anyMatch(button -> button.visible && button.getMessage().getString().equals(RELEASE)));
        test.runOnClient(client -> {
            client.gui.screen().onClose();
            if (client.gui.screen() != screen) throw new AssertionError("Returning from releases replaced lobby status");
            screen.onClose();
        });
    }

    private static void scrollTo(LobbyStatusScreen screen, String key) {
        for (int i = 0; i < 32 && visibleButton(screen, key) == null; i++) {
            if (!screen.mouseScrolled(screen.width / 2.0, 30, 0, -1)) return;
        }
    }

    private static net.minecraft.client.gui.components.Button visibleButton(LobbyStatusScreen screen, String key) {
        var label = net.minecraft.network.chat.Component.translatable(key);
        return screen.children().stream().filter(net.minecraft.client.gui.components.Button.class::isInstance)
            .map(net.minecraft.client.gui.components.Button.class::cast)
            .filter(button -> button.visible && button.active && button.getMessage().equals(label))
            .findFirst().orElse(null);
    }

    private static void click(LobbyStatusScreen screen, net.minecraft.client.gui.components.Button button) {
        screen.mouseClicked(BookAndLetterClientGameTest.click(button.getX() + 2, button.getY() + 2), false);
    }

    private static void tutorialAction(ClientGameTestContext test, Action action, Status expected) {
        test.runOnClient(client -> ClientLobbyTutorialState.request(action));
        test.waitFor(client -> ClientLobbyTutorialState.status() == expected);
    }

    private static TestWorldSave buildSource(ClientGameTestContext test) {
        try (var source = test.worldBuilder().setUseConsistentSettings(false).adjustSettings(settings -> settings.setSeed("1")).create()) {
            try {
                test.waitFor(client -> {
                    var room = ClientRoomState.view();
                    var own = room == null ? null : room.roster().own();
                    return room != null && room.lobbyStatus().stream().anyMatch(view ->
                        view.destination() == LobbyStatusView.Destination.FALLBACK
                            && view.tutorialAdmission() == LobbyStatusView.TutorialAdmission.NOT_REQUIRED)
                        && own != null && own.playerId().equals(client.player.getUUID())
                        && own.presence() == LobbyPresence.FALLBACK_WAITING && !own.maySetReady();
                });
            } catch (AssertionError missing) {
                var current = test.computeOnClient(client -> ClientRoomState.view());
                throw new AssertionError("Fallback room did not become ready. Last projection " + current, missing);
            }
            test.runOnClient(client -> {
                var menu = client.player.containerMenu;
                var book = new BookAndLetterScreen<>(menu, client.player);
                client.gui.setScreen(book);
                var workspace = book.bookWorkspaceToken();
                var panel = book.children().stream().filter(BookAndLettersPanel.class::isInstance)
                    .map(BookAndLettersPanel.class::cast).findFirst().orElseThrow();
                var title = net.minecraft.network.chat.Component.translatable("screen.veiled.lobby.status");
                var control = panel.children().stream().filter(net.minecraft.client.gui.components.Button.class::isInstance)
                    .map(net.minecraft.client.gui.components.Button.class::cast)
                    .filter(button -> button.visible && button.getMessage().equals(title)).findFirst().orElseThrow();
                book.mouseClicked(BookAndLetterClientGameTest.click(control.getX() + 2, control.getY() + 2), false);
                if (!(client.gui.screen() instanceof LobbyStatusScreen status))
                    throw new AssertionError("The waiting book could not open persistent lobby status");
                status.onClose();
                if (client.gui.screen() != book || !book.bookWorkspaceToken().equals(workspace) || client.player.containerMenu != menu)
                    throw new AssertionError("Closing status replaced the book, its workspace or its menu");
                if (!(book.getFocused() instanceof BookAndLettersPanel focused)
                        || !(focused.getFocused() instanceof net.minecraft.client.gui.components.Button button)
                        || !button.getMessage().equals(title))
                    throw new AssertionError("Closing status lost the book's lobby status focus");
                book.onClose();
            });
            source.getServer().runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                if (!ServerRuntime.get(server).scenes().isFallbackWaiting(player))
                    throw new AssertionError("Fallback placement was not retained");
                var level = server.overworld();
                for (var pos : BlockPos.betweenClosed(4, 248, 4, 12, 248, 12))
                    level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            });
            source.getServer().runCommand("save-all flush");
            return source.getWorldSave();
        }
    }

    private static void sealLobby(Path save, Path storage, net.methanium.veiled.server.lobby.PrimaryLobbyHostContract host,
            net.methanium.veiled.server.lobby.content.HostContentSnapshot content) throws IOException {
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
            .requiringNavigation().requiringMatchTemplate();
        var acoustics = new AcousticArtifactStore(worldRoot.resolve("acoustics"));
        acoustics.navigationArtifacts().save(RELEASE, 1, graph);
        acoustics.save(RELEASE, 1, topology);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, RELEASE, "Primary lobby", RELEASE,
            new CircularPlayArea(8, 8, 2), new VerticalPlayBounds(248, 251), SPAWN, List.of(), List.of(),
            GameConfigs.standard(), 1, null, null, 1, MapKind.LOBBY,
            new SpatialMetadata(List.of(new NamedLocation("arrival", "veiled.tutorial.status.active", SPAWN)), List.of()));
        new LobbyReleaseStore(storage.resolve("lobby-releases"), worldRoot, templates, acoustics, new SpatialArtifactPins())
            .seal(RELEASE, map, host, content);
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
