package net.methanium.veiled.map;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.fixtures.LobbyTestConnection;
import net.methanium.veiled.fixtures.OperatorElevation;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.authoring.MapEditorService;
import net.methanium.veiled.map.authoring.capture.CartographyBlockColorSampler;
import net.methanium.veiled.map.cartography.editing.CartographyPaintSource;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.cartography.raster.PixelSpan;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.diagnostic.FailureCauses;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;

public final class CartographyCaptureGameTests {
    @GameTest(maxTicks = 400)
    public void terrainCaptureYieldsAndCommitsOnePaintEdit(GameTestHelper helper) {
        withFixture(helper, fixture -> {
            long before = fixture.revision();
            var paint = fixture.submit(fixture.terrainPaint());
            fixture.advance();
            helper.assertFalse(paint.isDone(), "One world probe cannot finish both column scans");
            helper.assertTrue(fixture.revision() == before, "Partial capture must not update the document");

            return paint.thenAccept(commit -> {
                commit.deliverView().run();
                helper.assertTrue(commit.revision() == before + 1, "The terrain capture must commit one edit");
                var pixels = fixture.pixels();
                var sampler = new CartographyBlockColorSampler();
                for (int x = 0; x < 12; x++) {
                    int color = sampler.sampleSurface(fixture.editor.level(), fixture.origin.getX() + x, fixture.origin.getZ() + 1);
                    helper.assertTrue(pixels.sample(x, 1) == color, "The sliced capture lost a projected color at " + x);
                }
                helper.assertTrue(pixels.sample(12, 1) == 0, "The capture crossed the selected range");
            });
        });
    }

    @GameTest(maxTicks = 600)
    public void fullBrushQueueFinishesAcceptedSegmentsWithoutJoiningAcrossThePause(GameTestHelper helper) {
        withFixture(helper, fixture -> {
            int color = 0xFF123456;
            long before = fixture.revision();
            fixture.move(0);
            fixture.apply(new MapEditorAction.StartWorldBrush("base", color, 1, false, false, 0, 0));
            for (int x = 1; x <= 36; x++) {
                fixture.move(x);
                fixture.service.tickWorldBrush();
            }
            var paint = fixture.submit(new MapEditorAction.ControlWorldBrush(MapEditorAction.ControlWorldBrush.Command.FINISH));
            fixture.advance();
            helper.assertFalse(paint.isDone(), "Finish must wait for the accepted segment queue");
            helper.assertTrue(fixture.revision() == before, "Recording must not change the document");

            return paint.thenAccept(commit -> {
                commit.deliverView().run();
                helper.assertTrue(commit.revision() == before + 1, "Finish must commit one edit");
                var pixels = fixture.pixels();
                helper.assertTrue(pixels.sample(0, 1) == color && pixels.sample(31, 1) == color,
                    "The queue lost accepted points");
                helper.assertTrue(pixels.sample(32, 1) == 0 && pixels.sample(36, 1) == 0,
                    "Recording must pause before admitting an overflowing point");
                fixture.apply(new MapEditorAction.Undo());
                helper.assertTrue(fixture.pixels().tiles().isEmpty(), "One undo must remove the entire recording");
            });
        });
    }

    @GameTest(maxTicks = 400)
    public void terrainBrushClosesAfterReadingTheAcceptedSegmentInSlices(GameTestHelper helper) {
        withFixture(helper, fixture -> {
            long before = fixture.revision();
            double firstFeet = fixture.origin.getY() + 1.25;
            double lastFeet = firstFeet + 1;
            double z = fixture.origin.getZ() + 1.5;
            for (int x = 0; x <= 6; x++)
                fixture.level.setBlockAndUpdate(fixture.origin.offset(x, 0, 1), Blocks.STONE.defaultBlockState());
            fixture.editor.setPos(fixture.origin.getX() + .5, firstFeet, z);
            fixture.apply(new MapEditorAction.StartWorldBrush("base", 0, 1, true, false, 0, 0, CartographyPaintSource.BELOW_PLAYER));
            fixture.editor.setPos(fixture.origin.getX() + 6.5, lastFeet, z);
            fixture.service.tickWorldBrush();

            var paint = fixture.submit(new MapEditorAction.ControlWorldBrush(MapEditorAction.ControlWorldBrush.Command.CLOSE));
            fixture.advance();
            helper.assertFalse(paint.isDone(), "Close must wait for the remaining terrain reads");
            return paint.thenAccept(commit -> {
                commit.deliverView().run();
                helper.assertTrue(commit.revision() == before + 1, "The closed trace must commit once");
                var sampler = new CartographyBlockColorSampler();
                var pixels = fixture.pixels();
                for (int x = 0; x <= 6; x++) {
                    int color = sampler.sampleBelow(fixture.level, fixture.origin.getX() + x + .5, firstFeet + x / 6.0, z);
                    helper.assertTrue(pixels.sample(x, 1) == color, "The brush lost a graded column at " + x);
                }
            });
        });
    }

    @GameTest(maxTicks = 100)
    public void changedProjectionAndRevokedPermissionRetireCaptureBeforePainting(GameTestHelper helper) {
        withFixture(helper, fixture -> {
            var stale = fixture.submit(fixture.terrainPaint());
            fixture.advance();
            fixture.apply(new MapEditorAction.SetPageProjection("base", new MapProjection(fixture.origin.getX(), fixture.origin.getZ(), 0, 0, 2, 1)));
            long revision = fixture.revision();
            return fixture.expectFailure(stale, "error.veiled.map.editor_action_stale", revision)
                .thenCompose(ignored -> {
                    var revoked = fixture.submit(fixture.terrainPaint());
                    fixture.advance();
                    fixture.operator.restore(fixture.level.getServer());
                    return fixture.expectFailure(revoked, "error.veiled.map.editor_action_stale", revision);
                });
        });
    }

    @GameTest(maxTicks = 150)
    public void replacingTheConnectionCannotPublishTheOldCapture(GameTestHelper helper) {
        withFixture(helper, fixture -> {
            long before = fixture.revision();
            var capture = fixture.submit(fixture.terrainPaint());
            fixture.advance();
            fixture.replacement = LobbyTestConnection.replace(fixture.editor);
            return fixture.expectFailure(capture, "error.veiled.map.editor_action_stale", before);
        });
    }

    @GameTest(maxTicks = 400)
    public void workerRejectionAndTransformFailureLeaveTheCanvasUnchanged(GameTestHelper helper) {
        withFixture(helper, fixture -> {
            long before = fixture.revision();
            var invalid = fixture.submit(new MapEditorAction.PaintMapPixels("base", List.of(new PixelSpan(512, 0, 1, 0xFFFFFFFF))));
            return fixture.expectFailure(invalid, null, before).thenCompose(ignored -> {
                fixture.worker.close();
                var rejected = fixture.submit(fixture.terrainPaint());
                return fixture.expectFailure(rejected, "screen.veiled.cartography.worker_busy", before);
            });
        });
    }

    @GameTest(maxTicks = 100)
    public void discardingAnAdmittedFinishCancelsItsWorkerAndRetainsNoPartialEdit(GameTestHelper helper) {
        withFixture(helper, fixture -> {
            long before = fixture.revision();
            var executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(4));
            var worker = new WorldIoExecutor(executor);
            var release = new CompletableFuture<Void>();
            worker.submit(() -> release.get(10, TimeUnit.SECONDS));
            try {
                fixture.move(0);
                fixture.apply(new MapEditorAction.StartWorldBrush("base", 0xFF123456, 1, false, false, 0, 0));
                var view = fixture.service.status(fixture.editor.getUUID());
                var finish = new MapEditorAction.ControlWorldBrush(MapEditorAction.ControlWorldBrush.Command.FINISH);
                var work = fixture.service.transformCartography(fixture.editor, view.sessionId(), view.draftRevision(), finish, worker);
                fixture.service.advanceWorldValidation(new WorldWorkBudget(() -> 0L, 1, 64, 64));
                helper.assertTrue(executor.getQueue().size() == 1, "The finish transform must own a queued worker");
                fixture.apply(new MapEditorAction.ControlWorldBrush(MapEditorAction.ControlWorldBrush.Command.DISCARD));
                helper.assertTrue(executor.getQueue().isEmpty(), "Discard must cancel the admitted worker");
                return fixture.expectFailure(work, null, before);
            } finally {
                release.complete(null);
                worker.close();
            }
        });
    }

    @GameTest(maxTicks = 150)
    public void disconnectDiscardsTheIncompleteNorthProbe(GameTestHelper helper) {
        withFixture(helper, fixture -> {
            var document = fixture.service.workspaceFor(fixture.editor.getUUID()).document();
            long before = document.draftRevision();
            fixture.service.advanceWorldValidation(new WorldWorkBudget(() -> 0L, 1, 64, 64));
            var paint = fixture.submit(fixture.terrainPaint());
            var probes = new WorldWorkBudget(() -> 0L, 1, 3, 1);
            fixture.service.advanceWorldValidation(probes);
            helper.assertFalse(probes.canProbe(), "The surface probe and start of its north column must use all three permits");
            helper.assertFalse(paint.isDone(), "The north color must remain unfinished");
            fixture.service.abandon(fixture.editor.getUUID());
            var later = new WorldWorkBudget(() -> 0L, 1, 1, 1);
            fixture.service.advanceWorldValidation(later);
            helper.assertTrue(later.canProbe(), "A detached capture must not take another probe");

            return paint.handle((commit, failure) -> {
                helper.assertTrue(FailureCauses.unwrap(failure) instanceof java.util.concurrent.CancellationException,
                    "Detaching must cancel the suspended capture");
                helper.assertTrue(document.draftRevision() == before, "The captured cells must be discarded");
                return null;
            });
        });
    }

    private static void withFixture(GameTestHelper helper, Function<Fixture, CompletableFuture<?>> run) {
        var fixture = new Fixture(helper);
        helper.onEachTick(fixture::advance);
        try {
            run.apply(fixture).whenCompleteAsync((ignored, failure) -> {
                fixture.close();
                if (failure == null) helper.succeed();
                else helper.fail(String.valueOf(FailureCauses.unwrap(failure)));
            }, fixture.level.getServer());
        } catch (RuntimeException failure) {
            fixture.close();
            helper.fail(String.valueOf(failure));
        }
    }

    private static final class Fixture implements AutoCloseable {
        final GameTestHelper helper;
        final net.minecraft.server.level.ServerLevel level;
        final ServerPlayer editor;
        final OperatorElevation operator = new OperatorElevation();
        final WorldIoExecutor worker = new WorldIoExecutor();
        final MapEditorService service;
        final BlockPos origin;
        LobbyTestConnection replacement;

        Fixture(GameTestHelper helper) {
            this.helper = helper;
            level = helper.getLevel();
            editor = helper.makeMockServerPlayerInLevel();
            operator.grant(level.getServer(), editor);
            origin = helper.absolutePos(BlockPos.ZERO).atY(level.getMaxY() - 8);
            for (int x = 0; x < 12; x++) {
                level.setBlockAndUpdate(origin.offset(x, 0, 0), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(origin.offset(x, x % 2, 1), Blocks.STONE.defaultBlockState());
            }
            String id = "capture_" + UUID.randomUUID().toString().replace("-", "");
            var root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
            var repository = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService());
            var registry = new EditorRuntimeRegistry();
            service = new MapEditorService(repository, registry);
            var spawn = new PositionRegion(origin.getX(), origin.getY(), origin.getZ(), 0, 0, 4);
            var definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id, new CircularPlayArea(spawn.x(), spawn.z(), 32),
                spawn, List.of(new PlayerSlot(spawn, spawn)), List.of(spawn), GameConfigs.standard(), 1, spawn);
            registry.bind(editor.getUUID(), new RuntimeMap(definition, id, level, WorldPurpose.EDIT));
            service.createMap(editor, MapDraft.from(definition));
            apply(new MapEditorAction.CreateMap());
            apply(new MapEditorAction.SetPageProjection("base", new MapProjection(origin.getX(), origin.getZ(), 0, 0, 1, 1)));
        }

        void advance() {
            service.advanceWorldValidation(new WorldWorkBudget(() -> 0L, 1, 1, 1));
        }

        void apply(MapEditorAction action) {
            var view = service.status(editor.getUUID());
            service.applyAction(editor, view.sessionId(), view.draftRevision(), action);
        }

        CompletableFuture<MapEditorService.CartographyCommit> submit(MapEditorAction action) {
            var view = service.status(editor.getUUID());
            return service.transformCartography(editor, view.sessionId(), view.draftRevision(), action, worker);
        }

        MapEditorAction.PaintMapTerrain terrainPaint() {
            return new MapEditorAction.PaintMapTerrain("base", List.of(new PixelSpan(0, 1, 12, 0xFFFFFFFF)));
        }

        long revision() { return service.status(editor.getUUID()).draftRevision(); }

        net.methanium.veiled.map.cartography.raster.PixelLayer pixels() {
            return service.status(editor.getUUID()).definition().cartography().page("base").drawing().pixels();
        }

        void move(int x) {
            editor.setPos(origin.getX() + x + .5, origin.getY() + 3, origin.getZ() + 1.5);
        }

        CompletableFuture<Void> expectFailure(CompletableFuture<?> work, String key, long revision) {
            return work.handle((ignored, failure) -> {
                helper.assertTrue(failure != null, "Operation should have failed");
                if (key != null) {
                    var cause = FailureCauses.unwrap(failure);
                    helper.assertTrue(key.equals(cause.getMessage()), "Unexpected failure: " + cause);
                }
                helper.assertTrue(revision() == revision && pixels().tiles().isEmpty(), "Rejected work must leave the document untouched");
                return null;
            });
        }

        @Override public void close() {
            service.abandon(editor.getUUID());
            var server = level.getServer();
            operator.restore(server);
            worker.close();
            if (replacement != null) replacement.close();
            else if (server.getPlayerList().getPlayer(editor.getUUID()) == editor) server.getPlayerList().remove(editor);
        }
    }
}
