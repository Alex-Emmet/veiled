package net.methanium.veiled.server;

import com.mojang.authlib.GameProfile;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.methanium.veiled.connection.JoinState;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.connection.*;

import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.block.VeiledBlocks;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.fixtures.LobbyTestConnection;
import net.methanium.veiled.fixtures.OperatorElevation;
import net.methanium.veiled.game.session.state.AcousticSessionFixture;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticSearchMode;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationSourceLease;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.infrastructure.world.api.EditorWorlds;
import net.methanium.veiled.infrastructure.world.api.PreviewWorlds;
import net.methanium.veiled.infrastructure.world.preparation.PreparedSpatialRuntime;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorService;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.MapEditorWorldController;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.network.payload.gameplay.feedback.ActionResultPayload;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.runtime.ServerNextTickQueue;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.server.spatial.PlayerSceneTransitionService;
import net.methanium.veiled.server.spatial.PlayerSpatialContexts;
import net.methanium.veiled.server.spatial.VoiceContributionSink;
import net.methanium.veiled.server.spatial.VoiceRoutingRegistry;
import net.methanium.veiled.spatial.SpatialContextId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class EditorAuthorizationGameTests {
    @GameTest(maxTicks = 50000)
    public void previewRechecksPermissionWaitingAndEditorOwnership(GameTestHelper helper) {
        withPreviewWorld(helper, runtime -> {
            rejectPreview(helper, runtime, fixture -> fixture.server.getPlayerList().deop(new NameAndId(fixture.player().getGameProfile())),
                "error.veiled.permission_denied");
            rejectPreview(helper, runtime, fixture -> fixture.waiting = false, "error.veiled.waiting_state_required");
            rejectPreview(helper, runtime, fixture -> fixture.editorWorlds.open(fixture.player(), fixture.map.id()),
                "error.veiled.map.preview_requires_closed_editor");
            rejectPreview(helper, runtime, PreviewFixture::attachEditor, "error.veiled.map.preview_requires_closed_editor");
        });
    }

    @GameTest(maxTicks = 50000)
    public void previewFailureReportsOnceAndRetainsCleanupUntilRetry(GameTestHelper helper) {
        withPreviewWorld(helper, runtime -> {
            try (var fixture = new PreviewFixture(helper, runtime)) {
                var attempt = fixture.start();
                fixture.failCancellation = true;
                var preparationFailure = VeiledOperationException.translated("error.veiled.map.missing_template", "owned-template");
                var before = fixture.placement();
                attempt.completeExceptionally(preparationFailure);
                fixture.finishRequest();
                fixture.coordinator.finishPendingPreviews();
                fixture.assertRejected("error.veiled.map.missing_template", before);
                helper.assertTrue(fixture.feedback().getFirst().arguments().equals(List.of("owned-template")),
                    "Cleanup failure must not replace the preparation error");
                helper.assertTrue(preparationFailure.getSuppressed().length == 1
                    && "test cancellation failure".equals(preparationFailure.getSuppressed()[0].getMessage()),
                    "The preparation cause must retain its cleanup failure");
                helper.assertTrue(fixture.coordinator.releaseEmptyDeferredPreviews() == 1 && fixture.cancellations == 2,
                    "The retained cleanup must retry its failed cancellation");
                fixture.assertReleased();
            }
        });
    }

    @GameTest(maxTicks = 50000)
    public void previewReplacementIgnoresOldOperationAndOldConnection(GameTestHelper helper) {
        withPreviewWorld(helper, runtime -> {
            try (var fixture = new PreviewFixture(helper, runtime)) {
                var original = fixture.start();
                fixture.coordinator.exitMapPreview(fixture.player().getUUID());
                var current = fixture.start();
                original.completeExceptionally(new IllegalStateException("obsolete preview operation"));
                fixture.coordinator.finishPendingPreviews();
                helper.assertTrue(fixture.feedback().isEmpty() && fixture.coordinator.diagnostics().pending() == 1,
                    "The old request must not report or disturb its replacement");
                helper.assertTrue(fixture.coordinator.releaseEmptyDeferredPreviews() == 1
                    && fixture.pins.activelyPinned(fixture.map.id(), 1), "Only the obsolete request may release its pin");
                try (var replacement = LobbyTestConnection.replace(fixture.player())) {
                    current.completeExceptionally(new IllegalStateException("obsolete preview connection"));
                    fixture.coordinator.finishPendingPreviews();
                    helper.assertTrue(fixture.feedback().isEmpty() && feedback(replacement).isEmpty(),
                        "A replaced connection may not receive old preview failure feedback");
                    fixture.assertRetained();
                    fixture.coordinator.releaseEmptyDeferredPreviews();
                    fixture.assertReleased();
                }
            }
        });
    }

    @GameTest(maxTicks = 50000)
    public void authorizedPreviewAdmitsThePreparedRuntime(GameTestHelper helper) {
        withPreviewWorld(helper, runtime -> {
            for (var mode : List.of(GameType.CREATIVE, GameType.ADVENTURE)) {
                try (var fixture = new PreviewFixture(helper, runtime)) {
                    if (mode == GameType.ADVENTURE) fixture.compileNavigation();
                    var ready = fixture.start();
                    fixture.coordinator.finishPendingPreviews();
                    helper.assertTrue(fixture.coordinator.diagnostics().pending() == 1 && fixture.player().level() != runtime.level(),
                        "An unfinished preview must leave its requester in place");
                    ready.complete(null);
                    fixture.finishRequest();
                    helper.assertTrue(fixture.coordinator.diagnostics().active() == 1 && fixture.player().level() == runtime.level()
                        && fixture.player().gameMode.getGameModeForPlayer() == mode && fixture.preparationReleases == 1,
                        "A current authorized request must place the player and release preparation");
                    if (mode == GameType.ADVENTURE) {
                        var compiled = fixture.coordinator.compiledRuntime(runtime.level());
                        helper.assertTrue(compiled != null && compiled.contains(fixture.player()),
                            "Compiled preview must admit the player into its occupant registry");
                        fixture.assertVoiceHeld();
                    }
                    helper.assertTrue(fixture.feedback().isEmpty(), "Admission must not deliver failure feedback");
                    fixture.coordinator.exitMapPreview(fixture.player().getUUID());
                    fixture.assertReleased();
                }
            }
        });
    }

    private static void withPreviewWorld(GameTestHelper helper, Consumer<RuntimeMap> test) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        var id = "preview_authority_" + UUID.randomUUID().toString().replace("-", "");
        var world = MapWorldTestFixture.prepare(manager, id, UUID.randomUUID(), 3);
        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(world.isDone(), "The preview test world is still loading"))
            .thenExecute(() -> {
                var runtime = world.join();
                try {
                    test.accept(runtime);
                } catch (RuntimeException failure) {
                    helper.fail("Preview fixture failed: " + failure);
                } finally {
                    manager.worldHost.release(runtime);
                }
            }).thenSucceed();
    }

    private static void rejectPreview(GameTestHelper helper, RuntimeMap runtime, Consumer<PreviewFixture> change, String reason) {
        try (var fixture = new PreviewFixture(helper, runtime)) {
            var ready = fixture.start();
            change.accept(fixture);
            var before = fixture.placement();
            ready.complete(null);
            fixture.finishRequest();
            fixture.coordinator.finishPendingPreviews();
            fixture.assertRejected(reason, before);
            fixture.coordinator.releaseEmptyDeferredPreviews();
            fixture.assertReleased();
        }
    }

    private static List<ActionResultPayload> feedback(LobbyTestConnection connection) {
        return connection.channel().outboundMessages().stream()
            .filter(ClientboundCustomPayloadPacket.class::isInstance).map(ClientboundCustomPayloadPacket.class::cast)
            .map(ClientboundCustomPayloadPacket::payload).filter(ActionResultPayload.class::isInstance)
            .map(ActionResultPayload.class::cast).filter(payload -> payload.action().equals("preview_map")).toList();
    }

    private static final class PreviewFixture implements AutoCloseable {
        private record Placement(net.minecraft.server.level.ServerLevel level, Vec3 position, GameType mode,
                long contextSequence) {}

        final GameTestHelper helper;
        final MinecraftServer server;
        final RuntimeMap world;
        final LobbyTestConnection connection;
        final OperatorElevation operator = new OperatorElevation();
        final SpatialArtifactPins pins = new SpatialArtifactPins();
        final EditorRuntimeRegistry editorRuntimes = new EditorRuntimeRegistry();
        final MapAdministrationService editors;
        final MapEditorWorldController editorWorlds;
        final MapPreviewCoordinator coordinator;
        final PlayerSpatialContexts contexts = new PlayerSpatialContexts();
        final MapDefinition map;
        final ArrayDeque<CompletableFuture<Void>> preparations = new ArrayDeque<>();
        final CompletableFuture<RuntimeMap> editorCreation = new CompletableFuture<>();
        boolean waiting = true;
        boolean failCancellation;
        int cancellations;
        int preparationReleases;
        LobbyRelease compiledRelease;
        NavigationSourceLease navigation;
        WorldIoExecutor navigationWorker;
        AcousticRuntime acoustics;
        SpatialContextId voice;

        PreviewFixture(GameTestHelper helper, RuntimeMap runtime) {
            this.helper = helper;
            server = helper.getLevel().getServer();
            var spawn = runtime.definition().daySpawn();
            var id = "preview_fixture";
            var vertical = VerticalPlayBounds.aroundPositions(spawn, null, List.of(), List.of());
            map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
                new CircularPlayArea(spawn.x(), spawn.z(), 3), vertical, spawn, List.of(), List.of(), GameConfigs.standard(),
                1, null, null, 1, MapKind.LOBBY, SpatialMetadata.EMPTY);
            world = new RuntimeMap(map, runtime.runtimeId(), runtime.level(), WorldPurpose.PREVIEW);
            var repository = repository(map);
            editors = new MapAdministrationService(new MapEditorService(repository, editorRuntimes), () -> waiting);
            editorWorlds = new MapEditorWorldController(server, new ServerNextTickQueue(), editors, repository,
                editorWorlds(), null, editorRuntimes);
            var scenes = new PlayerSceneTransitionService(server, ServerRuntime.get(server).publicLobby(), contexts,
                player -> MinecraftPlayerAdapter.teleport(player, helper.getLevel(), new PositionRegion(
                    helper.absolutePos(BlockPos.ZERO).getX(), helper.absolutePos(BlockPos.ZERO).getY(),
                    helper.absolutePos(BlockPos.ZERO).getZ(), 0, 0, 1)));
            coordinator = new MapPreviewCoordinator(new MapPreviewCoordinator.Inputs(server, () -> {
                if (!waiting) throw new GameRuleException("WAITING_STATE_REQUIRED");
            }, false, editors, editorWorlds, repository, previewWorlds(), null, scenes));
            connection = LobbyTestConnection.join(server, new GameProfile(UUID.randomUUID(), "PreviewGate"));
            operator.grant(server, player());
        }

        private static MapRepository repository(MapDefinition map) {
            try {
                var repository = new MapRepository(new MapStore(Files.createTempDirectory("veiled-preview-admission-")),
                    new MapValidationService());
                repository.save(map);
                return repository;
            } catch (IOException failure) {
                throw new IllegalStateException("Cannot create preview fixture definition", failure);
            }
        }

        private EditorWorlds editorWorlds() {
            return (EditorWorlds) Proxy.newProxyInstance(EditorWorlds.class.getClassLoader(), new Class<?>[]{EditorWorlds.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "templateState" -> WorldState.AVAILABLE;
                    case "openEditorWorld" -> editorCreation();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        }

        private net.methanium.veiled.infrastructure.world.api.RuntimeCreation editorCreation() {
            return new net.methanium.veiled.infrastructure.world.api.RuntimeCreation() {
                @Override public String runtimeId() { return world.runtimeId(); }
                @Override public CompletableFuture<RuntimeMap> result() { return editorCreation.copy(); }
                @Override public RuntimeMap take() { throw new IllegalStateException("The editor fixture must stay pending"); }
                @Override public void cancel() { editorCreation.cancel(false); }
                @Override public CompletableFuture<Void> workersFinished() { return CompletableFuture.completedFuture(null); }
                @Override public CompletableFuture<Void> quiesced() { return workersFinished(); }
                @Override public CompletableFuture<Void> settled() { return workersFinished(); }
            };
        }

        private PreviewWorlds previewWorlds() {
            return (PreviewWorlds) Proxy.newProxyInstance(PreviewWorlds.class.getClassLoader(), new Class<?>[]{PreviewWorlds.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "templateState" -> WorldState.AVAILABLE;
                    case "artifactPins" -> pins;
                    case "submitArtifact" -> CompletableFuture.completedFuture(compiledRelease);
                    case "openPreviewWorld" -> MapWorldTestFixture.offeredMatch(world);
                    case "preparePreviewWorld" -> preparations.removeFirst();
                    case "prepareCompiledPreview" -> preparations.removeFirst().thenApply(ignored -> {
                        voice = (SpatialContextId) arguments[2];
                        acoustics = AcousticRuntime.forLobby(world.level(), AcousticSessionFixture.emptyTopology(),
                            AcousticSearchMode.SYNCHRONOUS_INDEXED, Runnable::run, voice, (VoiceContributionSink) arguments[3]);
                        return new PreparedSpatialRuntime(world, acoustics,
                            new NavigationTransferData(navigation, navigationWorker, new NavigationAccounting()), map.spatial());
                    });
                    case "cancelPreparation" -> {
                        cancellations++;
                        if (failCancellation) {
                            failCancellation = false;
                            throw new IllegalStateException("test cancellation failure");
                        }
                        yield null;
                    }
                    case "releasePreparation" -> { preparationReleases++; yield null; }
                    case "advanceRelease", "advanceShutdownRelease" -> {
                        if (acoustics != null) acoustics.release();
                        yield true;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        }

        ServerPlayer player() { return connection.player(); }
        List<ActionResultPayload> feedback() { return EditorAuthorizationGameTests.feedback(connection); }

        void compileNavigation() {
            var spawn = map.daySpawn();
            var graph = new NavigationGraph(1, NavigationGraph.STANDARD_PLAYER,
                List.of(new NavigationNode(0, new Vec3(spawn.x(), spawn.y(), spawn.z()))), List.of(List.of()), List.of());
            try {
                var store = new NavigationArtifactStore(Files.createTempDirectory("veiled-preview-navigation-"));
                store.save(map.id(), 1, graph);
                navigation = store.loadSource(map.id(), 1, List.of(), new NavigationAccounting(), () -> {}, null);
            } catch (IOException failure) {
                throw new IllegalStateException("Cannot create preview fixture navigation", failure);
            }
            navigationWorker = new WorldIoExecutor("preview-test-navigation", 2);
            var metadata = navigation.metadata();
            compiledRelease = new LobbyRelease(map.id(), LobbyRelease.LEGACY_FORMAT, graph.movementProfile(), map,
                List.of(new LobbyRelease.Artifact("navigation.bin", metadata.encodedBytes(), metadata.contentHash())));
        }

        CompletableFuture<Void> start() {
            var ready = new CompletableFuture<Void>();
            preparations.addLast(ready);
            coordinator.gotoMap(player().getUUID(), map.id());
            helper.assertTrue(ShutdownDeadline.after(Duration.ofSeconds(3), System::nanoTime).await(server, preparations::isEmpty),
                "The controlled preparation has not started");
            return ready;
        }

        void finishRequest() {
            helper.assertTrue(ShutdownDeadline.after(Duration.ofSeconds(3), System::nanoTime).await(server, () -> {
                coordinator.finishPendingPreviews();
                return coordinator.diagnostics().pending() == 0;
            }), "The ready preview did not reconcile");
        }

        void attachEditor() {
            var draft = MapDraft.fork("preview-competing-editor", map);
            var editor = new RuntimeMap(draft.build(), draft.id(), player().level(), WorldPurpose.EDIT);
            editorRuntimes.bind(player().getUUID(), editor);
            editors.create(player(), draft);
        }

        Placement placement() {
            var player = player();
            return new Placement(player.level(), player.position(), player.gameMode.getGameModeForPlayer(),
                contexts.current(player).contextSequence());
        }

        void assertRejected(String reason, Placement before) {
            helper.assertTrue(feedback().size() == 1, "The original request must receive exactly one failure: " + feedback());
            var failure = feedback().getFirst();
            helper.assertTrue(!failure.success() && "error.veiled.operation.preview_map".equals(failure.operationKey())
                && reason.equals(failure.messageKey()), "Unexpected feedback: " + failure);
            helper.assertTrue(before.equals(placement()) && preparationReleases == 0,
                "A denied preview must preserve placement and scene and retain preparation");
            assertRetained();
        }

        void assertRetained() {
            var state = coordinator.diagnostics();
            helper.assertTrue(state.active() == 0 && state.pending() == 0 && state.deferred() == 1 && state.cancelled() == 1,
                "The denied preview must transfer to the retained retirement owner: " + state);
            helper.assertTrue(pins.activelyPinned(map.id(), 1), "Retirement must retain the source pin");
        }

        void assertReleased() {
            helper.assertFalse(coordinator.hasAnyRuntimeOrCleanup() || pins.activelyPinned(map.id(), 1),
                "Retirement must release the world and source pin");
            if (voice != null) {
                try (var reclaimed = VoiceRoutingRegistry.forServer(server).open(voice)) {
                    helper.assertTrue(reclaimed != null, "Retirement must release the voice contribution independently of the world");
                }
            }
        }

        void assertVoiceHeld() {
            try (var duplicate = VoiceRoutingRegistry.forServer(server).open(voice)) {
                helper.fail("The current compiled preview must own its voice contribution");
            } catch (IllegalStateException occupied) {
                helper.assertTrue("Voice context already owned or server closed".equals(occupied.getMessage()),
                    "Unexpected voice ownership rejection: " + occupied);
            }
        }

        @Override public void close() {
            try {
                if (editorWorlds.hasPendingPreparation(player().getUUID())) {
                    editorWorlds.cancel(player());
                    editorWorlds.tick();
                }
                coordinator.exitMapPreview(player().getUUID());
                coordinator.releaseEmptyDeferredPreviews();
                if (editors.hasActiveSession(player().getUUID())) {
                    editorRuntimes.remove(player().getUUID());
                    editors.abandonStaleSession(player().getUUID());
                }
            } finally {
                operator.restore(server);
                connection.close();
                if (navigation != null) navigation.close();
                if (navigationWorker != null) navigationWorker.close();
            }
        }
    }

    @GameTest(maxTicks = 50000)
    public void editorCanPlaceAndBreakNormalBlocksAndRoomBorders(GameTestHelper helper) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.CREATIVE);
        manager.waitingRoster.setState(player.getUUID(), "EditorProbe", JoinState.EXPLICIT_YES);
        helper.assertFalse(manager.worldAccess().canModifyWorld(player), "Creative waiting participants must not edit the lobby");
        String id = "acoustic_editor_" + UUID.randomUUID().toString().replace("-", "");
        manager.worldHost.createNewEditorWorldAsync(id, player.getUUID(), 3).thenCompose(runtime ->
            manager.worldHost.prepareEditorWorld(runtime).thenApply(ignored -> runtime))
            .whenComplete((runtime, failure) -> helper.runAfterDelay(1, () -> {
                if (failure != null) { helper.fail("Editor preparation failed: " + failure); return; }
                try { checkEditor(helper, manager, player, id, runtime); }
                catch (Throwable error) { helper.fail(error.getMessage()); }
            }));
    }

    private static void checkEditor(GameTestHelper helper, GameManager manager, ServerPlayer player, String id,
            net.methanium.veiled.map.runtime.RuntimeMap runtime) {
        var spawn = manager.worldHost.finishNewEditorWorld(runtime);
        player.setGameMode(GameType.CREATIVE);
        manager.editorRuntimes.bind(player.getUUID(), runtime);
        try {
            manager.mapAdmin.create(player, id, id, new CircularPlayArea(spawn.x(), spawn.z(), 3), spawn);
            helper.assertFalse(manager.worldAccess().canModifyEditorWorld(player), "An editor session outside its world must not authorize editing");
            helper.assertTrue(manager.worldAccess().inventoryRestricted(player), "An editor outside its world remains restricted");
            MinecraftPlayerAdapter.teleport(player, runtime.level(), spawn);
            manager.editorRuntimes.remove(player.getUUID());
            manager.editorRuntimes.bind(player.getUUID(), new net.methanium.veiled.map.runtime.RuntimeMap(runtime.definition(), runtime.runtimeId(),
                runtime.level(), net.methanium.veiled.infrastructure.world.WorldPurpose.MATCH));
            helper.assertFalse(manager.worldAccess().canModifyEditorWorld(player), "A match runtime must never authorize editor changes");
            manager.editorRuntimes.remove(player.getUUID());
            manager.editorRuntimes.bind(player.getUUID(), runtime);
            helper.assertTrue(manager.worldAccess().canModifyEditorWorld(player), "The owning editor must be authorized");
            helper.assertTrue(manager.worldAccess().canModifyWorld(player), "The owning editor must be able to break blocks");
            helper.assertFalse(manager.worldAccess().inventoryRestricted(player), "The editor build inventory must be exempt");
            player.setPos(spawn.x() + 2, spawn.y(), spawn.z() + 2);
            BlockPos floor = BlockPos.containing(spawn.x(), spawn.y() - 1, spawn.z());
            runtime.level().setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
            placeAndBreak(helper, player, floor, Blocks.GOLD_BLOCK);
            placeAndBreak(helper, player, floor, VeiledBlocks.ROOM_BORDER);
            manager.mapAdmin.cancel(player);
            helper.assertFalse(manager.worldAccess().canModifyEditorWorld(player), "A runtime without an active editor session must not authorize editing");
            manager.editorRuntimes.remove(player.getUUID());
            helper.assertFalse(manager.worldAccess().canModifyEditorWorld(player), "A closed editor session must lose authorization");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeiledBlocks.ROOM_BORDER.asItem()));
            player.gameMode.useItemOn(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(floor).add(0, 0.5, 0), Direction.UP, floor, false));
            helper.assertTrue(player.level().getBlockState(floor.above()).isAir(), "Room-border placement outside an editor must be rejected");
            var map = new net.methanium.veiled.map.model.MapDefinition(net.methanium.veiled.map.model.MapDefinition.CURRENT_SCHEMA,
                id, id, id, new CircularPlayArea(spawn.x(), spawn.z(), 3), spawn,
                java.util.List.of(new net.methanium.veiled.map.model.position.PlayerSlot(spawn, spawn)), java.util.List.of(spawn),
                net.methanium.veiled.config.model.GameConfigs.standard(), 1);
            var topology = net.methanium.veiled.game.session.state.AcousticSessionFixture.emptyTopology();
            var matchWorld = new net.methanium.veiled.map.runtime.RuntimeMap(map, runtime.runtimeId(), runtime.level(), net.methanium.veiled.infrastructure.world.WorldPurpose.MATCH);
            var prepared = new net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime(matchWorld,
                new net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime(runtime.level(), topology),
                new net.methanium.veiled.position.RuntimePositionPlan(java.util.Map.of(0, new net.methanium.veiled.spatial.geometry.AcousticRoomId(0))));
            var roster = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(
                new net.methanium.veiled.game.content.role.roster.model.RosterCounts(1, 0, 0, 0), manager.content.roles().keySet().stream()
                    .filter(roleId -> !java.util.Set.of("hitman", "hunter", "devourer", "scythe", "plaguebearer",
                        "martyr", "demagogue", "provocateur", "prosecutor", "turncoat", "heretic").contains(roleId))
                    .collect(java.util.stream.Collectors.toUnmodifiableSet()));
            var session = manager.sessions.create(net.methanium.veiled.game.session.state.MatchId.create(), map.gameDefaults(), roster,
                java.util.List.of(player.getUUID()), java.util.Set.of(player.getUUID()), java.util.Map.of(player.getUUID(), "EditorProbe"),
                prepared, new net.methanium.veiled.game.content.role.roster.model.RoleRoster(java.util.Map.of(), java.util.List.of(), roster.publicCounts()),
                net.methanium.veiled.game.content.setup.MatchSetupPlan.empty(), 1);
            manager.matchRuntime.replaceForFixture(new net.methanium.veiled.server.lifecycle.ActiveMatch(session, prepared));
            try {
                helper.assertFalse(manager.worldAccess().canModifyWorld(player), "Creative match participants must not edit worlds");
                helper.assertTrue(manager.worldAccess().inventoryRestricted(player), "Match participants must have restricted inventories");
                player.level().setBlockAndUpdate(floor.above(), Blocks.GOLD_BLOCK.defaultBlockState());
                helper.assertFalse(player.gameMode.destroyBlock(floor.above()), "A Creative match participant must not break blocks");
            } finally {
                manager.matchRuntime.replaceForFixture(null);
            }
        } finally {
            MinecraftPlayerAdapter.teleport(player, helper.getLevel(), new PositionRegion(
                helper.absolutePos(BlockPos.ZERO).getX(), helper.absolutePos(BlockPos.ZERO).getY(),
                helper.absolutePos(BlockPos.ZERO).getZ(), 0, 0, 1));
            manager.mapAdmin.cancel(player);
            manager.editorRuntimes.remove(player.getUUID());
            manager.waitingRoster.setState(player.getUUID(), "EditorProbe", JoinState.EXPLICIT_NO);
            helper.assertTrue(manager.worldAccess().canModifyWorld(player), "Nonparticipants must retain vanilla world-edit permissions");
            manager.worldHost.release(runtime);
            player.discard();
        }
        helper.succeed();
    }

    private static void placeAndBreak(GameTestHelper helper, ServerPlayer player, BlockPos floor, Block block) {
        var stack = new ItemStack(block.asItem());
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        player.gameMode.useItemOn(player, player.level(), stack, InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atCenterOf(floor).add(0, 0.5, 0), Direction.UP, floor, false));
        helper.assertTrue(player.level().getBlockState(floor.above()).is(block), "Block placement did not reach the server: " + block);
        helper.assertTrue(player.gameMode.destroyBlock(floor.above()), "Block breaking was rejected: " + block);
        helper.assertTrue(player.level().getBlockState(floor.above()).isAir(), "Broken block remained in the editor: " + block);
    }
}
