package net.methanium.veiled.map.persistence;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.fixtures.LobbyTestConnection;
import net.methanium.veiled.fixtures.OperatorElevation;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.infrastructure.world.api.EditorWorlds;
import net.methanium.veiled.infrastructure.world.api.RuntimeCreation;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.authoring.MapEditorService;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.MapEditorWorldController;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.server.diagnostic.FailureCauses;
import net.methanium.veiled.server.runtime.ServerNextTickQueue;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;

public final class MapCreationAdmissionGameTests {
    @GameTest(maxTicks = 300)
    public void scanAndEditorPreparationOwnTheSameTarget(GameTestHelper helper) throws IOException {
        var fixture = new Fixture(helper);
        var admission = fixture.create();
        var sequence = helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(fixture.scanning.isDone(), "The scan has not reached the storage worker"))
            .thenExecute(() -> {
                helper.assertTrue(fixture.scanning.join(), "Durable admission must run off the server thread");
                helper.assertFalse(admission.isDone(), "An unfinished scan must not admit creation");
                helper.assertTrue(fixture.controller.hasPendingPreparation(fixture.editor.getUUID()), "The editor must own the scan");
                helper.assertTrue(fixture.storage.conflicts("target", "target"), "The scan must reserve its target");
                expectTargetConflict(fixture.storage);
                var contender = helper.makeMockServerPlayerInLevel();
                var operator = new OperatorElevation();
                operator.grant(fixture.server, contender);
                try {
                    fixture.controller.create(contender, "target", 4, null, MapKind.LOBBY, () -> {});
                    throw new AssertionError("A second editor admitted the same target");
                } catch (VeiledOperationException failure) {
                    helper.assertTrue(failure.translationKey().orElseThrow().equals("error.veiled.map.preparing_for_edit"),
                        "Unexpected competing request result: " + failure);
                } finally {
                    operator.restore(fixture.server);
                    fixture.server.getPlayerList().remove(contender);
                }
                var serverTask = new CompletableFuture<Void>();
                fixture.queue.schedule(fixture.server, () -> serverTask.complete(null));
                fixture.tick();
                helper.assertTrue(serverTask.isDone(), "The server must continue unrelated tasks while the scan is held");
                helper.assertTrue(admission.cancel(false), "The caller may discard its admission result");
                fixture.releaseScan.complete(null);
            });
        fixture.await(sequence, () -> fixture.materializations == 1, "The caller's cancelled receipt must not cancel server ownership")
            .thenExecute(() -> {
                helper.assertTrue(fixture.storage.conflicts("target", "target"), "The target must remain reserved during preparation");
                expectTargetConflict(fixture.storage);
                fixture.prepared.complete(null);
            });
        fixture.await(sequence, () -> fixture.maps.hasActiveSession(fixture.editor.getUUID()), "The prepared editor must be adopted");
        fixture.finish(sequence, () -> {
            helper.assertFalse(fixture.storage.busy(), "Adoption must release the target reservation");
            helper.assertTrue(fixture.materializations == 1, "The request must materialize only once");
        });
    }

    @GameTest(maxTicks = 300)
    public void cancelBeforeScanRetainsTheQueuedReservation(GameTestHelper helper) throws IOException {
        expectRejection(helper, Change.CANCEL_QUEUED);
    }

    @GameTest(maxTicks = 300)
    public void cancelDuringScanRetainsTheWorkerReservation(GameTestHelper helper) throws IOException {
        expectRejection(helper, Change.CANCEL_SCANNING);
    }

    @GameTest(maxTicks = 300)
    public void canceledPreparationRetainsTheTargetUntilRuntimeRetirement(GameTestHelper helper) throws IOException {
        var fixture = new Fixture(helper);
        var admission = fixture.create();
        fixture.releaseScan.complete(null);
        var sequence = helper.startSequence();
        fixture.await(sequence, () -> admission.isDone() && fixture.preparing, "The editor has not started its chunk work")
            .thenExecute(() -> {
                admission.join();
                fixture.controller.cancel(fixture.editor);
                fixture.tick();
                helper.assertTrue(fixture.prepared.isCancelled(), "The canceled readiness is visible before retirement");
                helper.assertTrue(fixture.controller.hasDeferredCleanup(), "The runtime still owns chunk retirement");
                expectTargetConflict(fixture.storage);
                fixture.retirementFinished = true;
                fixture.controller.retryDeferredCleanup();
            });
        fixture.finish(sequence, () -> {
            helper.assertFalse(fixture.storage.busy(), "Actual runtime retirement must release the target");
            helper.assertFalse(fixture.maps.hasActiveSession(fixture.editor.getUUID()), "The canceled editor must not be adopted");
        });
    }

    @GameTest(maxTicks = 300)
    public void revokedPermissionRejectsAdmission(GameTestHelper helper) throws IOException {
        expectRejection(helper, Change.REVOKE);
    }

    @GameTest(maxTicks = 300)
    public void changedWaitingStateRejectsAdmission(GameTestHelper helper) throws IOException {
        expectRejection(helper, Change.LEAVE_WAITING);
    }

    @GameTest(maxTicks = 300)
    public void newlyOpenedPreviewRejectsAdmission(GameTestHelper helper) throws IOException {
        expectRejection(helper, Change.OPEN_PREVIEW);
    }

    @GameTest(maxTicks = 300)
    public void newlyAttachedEditorRejectsAdmission(GameTestHelper helper) throws IOException {
        expectRejection(helper, Change.ATTACH_OTHER_EDITOR);
    }

    @GameTest(maxTicks = 300)
    public void replacementConnectionDoesNotInheritAdmission(GameTestHelper helper) throws IOException {
        expectRejection(helper, Change.RECONNECT);
    }

    @GameTest(maxTicks = 300)
    public void retainedDeletionDiscoveredDuringScanRejectsAdmission(GameTestHelper helper) throws IOException {
        expectRejection(helper, Change.RETAIN_DELETION);
    }

    @GameTest(maxTicks = 300)
    public void replacedForkSourceRejectsAdmission(GameTestHelper helper) throws IOException {
        expectRejection(helper, Change.REPLACE_SOURCE);
    }

    @GameTest(maxTicks = 300)
    public void replacedForkSourceRejectsEditorAdoption(GameTestHelper helper) throws IOException {
        var fixture = new Fixture(helper);
        fixture.repository.save(fixture.definition("source", 1));
        var admission = fixture.fork();
        fixture.releaseScan.complete(null);
        var sequence = helper.startSequence();
        fixture.await(sequence, () -> fixture.preparing, "The fork has not begun editor preparation")
            .thenExecute(() -> {
                admission.join();
                fixture.repository.save(fixture.definition("source", 2));
                fixture.retirementFinished = true;
                fixture.prepared.complete(null);
            });
        fixture.await(sequence, () -> !fixture.storage.busy(), "The rejected fork runtime must settle");
        fixture.finish(sequence, () -> {
            helper.assertTrue(fixture.materializations == 1, "The fork must reach world preparation before the source changes");
            helper.assertFalse(fixture.maps.hasActiveSession(fixture.editor.getUUID()), "The stale fork must not open");
            helper.assertTrue(fixture.repository.get("source").revision() == 2, "Cleanup must preserve the newer source");
        });
    }

    private enum Change {
        CANCEL_QUEUED("Editor creation cancelled"),
        CANCEL_SCANNING("Editor creation cancelled"),
        REVOKE("error.veiled.permission_denied"),
        LEAVE_WAITING("MAP_EDITING_REQUIRES_WAITING"),
        OPEN_PREVIEW("error.veiled.map.exit_preview_first"),
        ATTACH_OTHER_EDITOR("error.veiled.map.already_editing"),
        RECONNECT("Editor connection is no longer current"),
        RETAIN_DELETION("error.veiled.map.duplicate_id"),
        REPLACE_SOURCE("error.veiled.map.definition_changed_save_again");

        final String failure;
        Change(String failure) { this.failure = failure; }
    }

    private static void expectRejection(GameTestHelper helper, Change change) throws IOException {
        var fixture = new Fixture(helper);
        if (change == Change.CANCEL_QUEUED) fixture.blockBeforeScan();
        if (change == Change.REPLACE_SOURCE) fixture.repository.save(fixture.definition("source", 1));
        var admission = change == Change.REPLACE_SOURCE
            ? fixture.fork()
            : fixture.create();
        var sequence = helper.startSequence()
            .thenWaitUntil(() -> {
                if (change == Change.CANCEL_QUEUED) {
                    helper.assertFalse(fixture.scanning.isDone(), "The scan must still be queued");
                } else {
                    helper.assertTrue(fixture.scanning.isDone(), "The storage worker has not entered the scan");
                }
            })
            .thenExecute(() -> {
                switch (change) {
                    case CANCEL_QUEUED, CANCEL_SCANNING -> fixture.controller.cancel(fixture.editor);
                    case REVOKE -> fixture.server.getPlayerList().deop(new NameAndId(fixture.editor.getGameProfile()));
                    case LEAVE_WAITING -> fixture.waiting = false;
                    case OPEN_PREVIEW -> fixture.preview = true;
                    case ATTACH_OTHER_EDITOR -> {
                        fixture.runtimes.bind(fixture.editor.getUUID(),
                            new RuntimeMap(fixture.definition("other", 1), "other", helper.getLevel(), WorldPurpose.EDIT));
                        fixture.maps.create(fixture.editor, "other", 2);
                    }
                    case RECONNECT -> fixture.replacement = LobbyTestConnection.replace(fixture.editor);
                    case RETAIN_DELETION -> fixture.repository.retainDeletion("target", "target", UUID.randomUUID().toString());
                    case REPLACE_SOURCE -> fixture.repository.save(fixture.definition("source", 2));
                }
                helper.assertTrue(fixture.storage.conflicts("target", "target"), "A stale request still owns its queued or running scan");
                fixture.releaseQueue.complete(null);
                fixture.releaseScan.complete(null);
            });
        fixture.await(sequence, () -> admission.isDone() && !fixture.storage.busy(), "The rejected admission must settle and release the target");
        fixture.finish(sequence, () -> {
            var failure = FailureCauses.unwrap(admission.handle((ignored, error) -> error).join());
            helper.assertTrue(failure != null && change.failure.equals(failure.getMessage()), "Unexpected admission rejection: " + failure);
            helper.assertTrue(fixture.materializations == 0, "A stale admission must not materialize a world");
            helper.assertFalse(fixture.controller.hasPendingPreparation(), "The rejected operation must retire");
            if (change == Change.ATTACH_OTHER_EDITOR) {
                helper.assertTrue(fixture.maps.hasActiveSession(fixture.editor.getUUID()), "Rejection must preserve the newer editor");
            }
        });
    }

    private static void expectTargetConflict(MapStorageCoordinator storage) {
        try (var ignored = storage.reserve("target", "target")) {
            throw new AssertionError("Another operation acquired the reserved target");
        } catch (IllegalStateException conflict) {
            if (!"Map storage is busy".equals(conflict.getMessage())) throw conflict;
        }
    }

    private static final class Fixture implements AutoCloseable {
        final GameTestHelper helper;
        final net.minecraft.server.MinecraftServer server;
        final ServerPlayer editor;
        final MapStorageCoordinator storage = new MapStorageCoordinator();
        final ServerNextTickQueue queue = new ServerNextTickQueue();
        final CompletableFuture<Boolean> scanning = new CompletableFuture<>();
        final CompletableFuture<Void> releaseScan = new CompletableFuture<>();
        final CompletableFuture<Void> releaseQueue = new CompletableFuture<>();
        final CompletableFuture<Void> prepared = new CompletableFuture<>();
        final MapRepository repository;
        final MapAdministrationService maps;
        final MapEditorWorldController controller;
        final EditorRuntimeRegistry runtimes = new EditorRuntimeRegistry();
        final OperatorElevation operator = new OperatorElevation();
        final PositionRegion spawn;
        boolean waiting = true;
        boolean preview;
        boolean preparing;
        boolean retirementFinished;
        int materializations;
        LobbyTestConnection replacement;

        Fixture(GameTestHelper helper) throws IOException {
            this.helper = helper;
            server = helper.getLevel().getServer();
            editor = helper.makeMockServerPlayerInLevel();
            operator.grant(server, editor);
            repository = new MapRepository(new MapStore(Files.createTempDirectory("veiled-map-admission-")),
                new MapValidationService());
            maps = new MapAdministrationService(new MapEditorService(repository, runtimes), () -> waiting);
            var point = helper.absolutePos(BlockPos.ZERO);
            spawn = new PositionRegion(point.getX(), point.getY(), point.getZ(), 0, 0, 2);
            var worlds = (EditorWorlds) Proxy.newProxyInstance(EditorWorlds.class.getClassLoader(), new Class<?>[]{EditorWorlds.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "openNewEditorWorld", "openForkEditorWorld" -> {
                        helper.assertTrue(storage.conflicts("target", "target"), "World creation must inherit the scan's target");
                        materializations++;
                        yield new CreatedRuntime(new RuntimeMap(definition("target", 1), "target", helper.getLevel(), WorldPurpose.EDIT));
                    }
                    case "templateState" -> WorldState.AVAILABLE;
                    case "prepareEditorWorld" -> {
                        preparing = true;
                        yield prepared;
                    }
                    case "cancelPreparation" -> { prepared.cancel(false); yield null; }
                    case "advanceRelease", "advanceShutdownRelease" -> retirementFinished;
                    case "finishNewEditorWorld" -> spawn;
                    case "leaveScene", "releasePreparation", "enterLobby" -> null;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
            var admission = new MapCreationAdmission(storage, id -> {
                scanning.complete(!server.isSameThread());
                try {
                    releaseScan.get(15, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new IllegalStateException("Test scan barrier failed", failure);
                }
            });
            controller = new MapEditorWorldController(server, queue, maps, repository, worlds, null, runtimes, null, 8, admission);
        }

        MapDefinition definition(String id, long revision) {
            var vertical = VerticalPlayBounds.aroundPositions(spawn, null, List.of(), List.of());
            return new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
                new CircularPlayArea(spawn.x(), spawn.z(), 4), vertical, spawn, List.of(), List.of(),
                GameConfigs.standard(), revision, null, null, revision, MapKind.LOBBY, SpatialMetadata.EMPTY);
        }

        CompletableFuture<Void> create() {
            return controller.create(editor, "target", 4, null, MapKind.LOBBY, () -> {
                if (preview) throw VeiledOperationException.translated("error.veiled.map.exit_preview_first");
            });
        }

        CompletableFuture<Void> fork() {
            return controller.cloneMap(editor, "source", "target", true, () -> {});
        }

        void blockBeforeScan() {
            var blocker = storage.reserve("unrelated", "unrelated");
            storage.submit(blocker, () -> releaseQueue.get(15, TimeUnit.SECONDS))
                .whenComplete((ignored, failure) -> blocker.close());
        }

        void tick() {
            queue.runScheduled(server);
            controller.tick();
        }

        GameTestSequence await(GameTestSequence sequence, BooleanSupplier done, String reason) {
            return sequence.thenWaitUntil(() -> {
                tick();
                helper.assertTrue(done.getAsBoolean(), reason);
            });
        }

        void finish(GameTestSequence sequence, Runnable verify) {
            sequence.thenExecute(() -> {
                try { verify.run(); }
                finally { close(); }
            }).thenSucceed();
        }

        @Override public void close() {
            operator.restore(server);
            maps.abandonStaleSession(editor.getUUID());
            var runtime = runtimes.get(editor.getUUID());
            if (runtime != null) runtimes.remove(editor.getUUID(), runtime);
            if (replacement != null) {
                replacement.close();
            } else {
                server.getPlayerList().remove(editor);
            }
            storage.close();
        }
    }

    private record CreatedRuntime(RuntimeMap runtime) implements RuntimeCreation {
        @Override public String runtimeId() { return runtime.runtimeId(); }
        @Override public CompletableFuture<RuntimeMap> result() { return CompletableFuture.completedFuture(runtime); }
        @Override public RuntimeMap take() { return runtime; }
        @Override public void cancel() {}
        @Override public CompletableFuture<Void> workersFinished() { return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Void> quiesced() { return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Void> settled() { return CompletableFuture.completedFuture(null); }
    }
}
