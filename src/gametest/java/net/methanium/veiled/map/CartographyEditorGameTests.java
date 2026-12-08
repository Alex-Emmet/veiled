package net.methanium.veiled.map;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.authoring.MapEditorService;
import net.methanium.veiled.map.authoring.capture.CartographyBlockColorSampler;
import net.methanium.veiled.map.authoring.capture.CartographyTerrainPainter;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.RuntimeMap;

import java.util.*;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;

public final class CartographyEditorGameTests {
    @GameTest public void terrainPaintPreservesProjectedColorsAndGaps(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(BlockPos.ZERO).atY(level.getMaxY() - 8);
        var stone = Blocks.STONE.defaultBlockState();
        for (int x : new int[] {0, 1, 2, 4}) {
            level.setBlockAndUpdate(origin.offset(x, 0, 0), stone);
            level.setBlockAndUpdate(origin.offset(x, x == 2 ? 1 : 0, 1), stone);
        }

        var sampler = new CartographyBlockColorSampler();
        int baseColor = sampler.sampleSurface(level, origin.getX(), origin.getZ() + 1);
        int shadedColor = sampler.sampleSurface(level, origin.getX() + 2, origin.getZ() + 1);
        helper.assertTrue(baseColor != shadedColor, "Raised terrain should shade against its north column");

        var projection = new MapProjection(origin.getX(), origin.getZ(), 0, 0, 1, 1);
        var page = new MapPage("base", "Terrain", 5, 2, projection, MapDrawing.empty(), List.of(), List.of());
        var mask = List.of(new PixelSpan(4, 1, 1, 0xFFFFFFFF), new PixelSpan(1, 1, 2, 0xFFFFFFFF),
            new PixelSpan(0, 1, 2, 0xFFFFFFFF));
        var expected = List.of(new PixelSpan(0, 1, 2, baseColor), new PixelSpan(2, 1, 1, shadedColor),
            new PixelSpan(4, 1, 1, baseColor));

        var painted = new CartographyTerrainPainter(sampler).paintSurface(level, page, mask);
        helper.assertTrue(painted.equals(expected), "Terrain output differs from projected column colors: " + painted);
        helper.succeed();
    }

    @GameTest public void collaborativeDrawingsRejectStaleEditsAndSurviveUndoAndSave(GameTestHelper helper) throws Exception {
        var first = helper.makeMockServerPlayerInLevel(); var second = helper.makeMockServerPlayerInLevel();
        String id = "cartography_" + UUID.randomUUID().toString().replace("-", "");
        var root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
        var store = new MapStore(root.resolve("maps")); var repository = new MapRepository(store, new MapValidationService());
        var registry = new EditorRuntimeRegistry(); var service = new MapEditorService(repository, registry);
        var spawn = new PositionRegion(0, 64, 0, 0, 0, 1);
        var definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id, new CircularPlayArea(0, 0, 32), spawn,
            List.of(new PlayerSlot(spawn, spawn)), List.of(spawn), GameConfigs.standard(), 1, new PositionRegion(0, 64, 0, 0, 0, 16));
        var runtime = new RuntimeMap(definition, id, helper.getLevel(), WorldPurpose.EDIT);
        registry.bind(first.getUUID(), runtime); registry.bind(second.getUUID(), runtime);
        service.createMap(first, MapDraft.from(definition)); service.editMap(second, id);
        try {
            apply(service, first, new MapEditorAction.CreateMap());
            apply(service, first, new MapEditorAction.AddPage("bridge", "Shared bridge"));
            var before = service.status(second.getUUID());
            var spans = PixelPainting.line(10, 10, 100, 100, 0xFF493426);
            var pixels = PixelLayer.empty().paint(spans, 512, 512);
            apply(service, first, new MapEditorAction.PaintMapPixels("bridge", spans));
            try { service.applyAction(second, before.sessionId(), before.draftRevision(), new MapEditorAction.RenamePage("bridge", "Stale")); helper.fail("Accepted a stale drawing edit"); }
            catch (VeiledOperationException expected) {}
            helper.assertTrue(service.status(second.getUUID()).definition().cartography().page("bridge").drawing().pixels().equals(pixels), "Shared canvas differs");
            apply(service, second, new MapEditorAction.Undo());
            helper.assertTrue(service.status(first.getUUID()).definition().cartography().page("bridge").drawing().pixels().tiles().isEmpty(), "One undo must remove the entire paint gesture");
            apply(service, first, new MapEditorAction.Redo());
            helper.assertTrue(service.status(second.getUUID()).definition().cartography().page("bridge").drawing().pixels().equals(pixels), "Redo did not restore every cell for collaborators");
            var link = new MapHotspot("stairs", "Bridge", List.of(new MapPoint(0, 0), new MapPoint(10, 0), new MapPoint(10, 10)), 1,
                new MapHotspotAction.OpenPage("bridge", new MapPoint(20, 20)));
            var reverse = new MapHotspot("return", "Village", link.polygon(), 1, new MapHotspotAction.OpenPage("base", new MapPoint(20, 20)));
            apply(service, second, new MapEditorAction.AddReciprocalMapHotspot("base", link, reverse));
            apply(service, first, new MapEditorAction.Undo());
            helper.assertTrue(service.status(first.getUUID()).definition().cartography().page("base").hotspots().isEmpty(), "Undo did not remove just the link");
            helper.assertTrue(service.status(first.getUUID()).definition().cartography().page("bridge").hotspots().isEmpty(), "Reciprocal links need one undo step");
            helper.assertTrue(service.status(first.getUUID()).definition().cartography().page("bridge").drawing().pixels().equals(pixels), "Undo removed unrelated paint");
            apply(service, first, new MapEditorAction.Redo());
            var saved = service.status(first.getUUID()).definition();
            store.save(saved); helper.assertTrue(store.loadAll().current().getFirst().cartography().equals(saved.cartography()), "Save lost drawings");
            apply(service, first, new MapEditorAction.DisableMap()); apply(service, second, new MapEditorAction.Undo());
            helper.assertTrue(service.status(second.getUUID()).definition().cartography().equals(saved.cartography()), "Disable was not undoable");
            long revision = service.status(first.getUUID()).draftRevision();
            try { apply(service, first, new MapEditorAction.RemovePage("bridge")); helper.fail("Deleted a page with incoming links"); }
            catch (net.methanium.veiled.map.validation.MapCompilationException expected) {
                helper.assertTrue(expected.issues().getFirst().code().equals("cartography.incoming"), "Wrong page deletion failure");
            }
            helper.assertTrue(service.status(first.getUUID()).draftRevision() == revision, "Rejected action changed revision");
            var beforeBrush = service.status(first.getUUID()).definition().cartography();
            apply(service, first, new MapEditorAction.StartWorldBrush("base", 0xFF123456, 3, true, false, 0, 0));
            var identity = new net.minecraft.server.players.NameAndId(first.getGameProfile());
            helper.getLevel().getServer().getPlayerList().op(identity,
                Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), Optional.empty());
            var position = first.position();
            try {
                first.setPos(position.x() + 8, position.y() + 10, position.z());
                service.tickWorldBrush();
            } finally {
                first.setPos(position.x(), position.y(), position.z());
                helper.getLevel().getServer().getPlayerList().deop(identity);
            }
            apply(service, first, new MapEditorAction.ControlWorldBrush(MapEditorAction.ControlWorldBrush.Command.PAUSE));
            helper.assertTrue(service.status(first.getUUID()).draftRevision() == revision, "Recording changed the shared draft");
            apply(service, first, new MapEditorAction.ControlWorldBrush(MapEditorAction.ControlWorldBrush.Command.CLOSE));
            helper.assertTrue(service.status(first.getUUID()).draftRevision() == revision + 1, "Finish was not exactly one mutation");
            var painted = service.status(first.getUUID()).definition().cartography().page("base").drawing().pixels();
            var projected = beforeBrush.page("base").projection().project(position.x() + 8, position.z());
            helper.assertTrue(painted.sample((int) Math.floor(projected.x()), (int) Math.floor(projected.y())) == 0xFF123456,
                "World brush did not interpolate X/Z while ignoring the Y change");
            apply(service, first, new MapEditorAction.Undo());
            helper.assertTrue(service.status(first.getUUID()).definition().cartography().equals(beforeBrush), "One undo did not restore the pre-brush document");
            apply(service, first, new MapEditorAction.StartWorldBrush("base", 0xFF123456, 1, false, false, 0, 0));
            apply(service, first, new MapEditorAction.ControlWorldBrush(MapEditorAction.ControlWorldBrush.Command.DISCARD));
            helper.assertTrue(service.status(first.getUUID()).definition().cartography().equals(beforeBrush), "Discard changed the document");
            apply(service, first, new MapEditorAction.StartWorldBrush("base", 0xFF123456, 1, false, false, 0, 0));
            apply(service, second, new MapEditorAction.RenamePage("base", "Concurrent change"));
            try {
                apply(service, first, new MapEditorAction.ControlWorldBrush(MapEditorAction.ControlWorldBrush.Command.FINISH));
                helper.fail("World brush overwrote a concurrent edit");
            } catch (IllegalArgumentException expected) {}
            apply(service, first, new MapEditorAction.ControlWorldBrush(MapEditorAction.ControlWorldBrush.Command.DISCARD));
            for (boolean abandon : new boolean[] {false, true}) {
                apply(service, first, new MapEditorAction.CaptureMapCorner("base", "capture", true, 0, "Capture"));
                if (abandon) service.abandon(first.getUUID()); else service.cancel(first);
                service.editMap(first, id);
                try {
                    apply(service, first, new MapEditorAction.CaptureMapCorner("base", "capture", false, 0, "Capture"));
                    helper.fail("Reused a captured corner after closing the session");
                } catch (net.methanium.veiled.map.validation.MapCompilationException expected) {
                    helper.assertTrue(expected.issues().getFirst().code().equals("cartography.region"), "Wrong capture failure");
                }
            }
            helper.succeed();
        } finally { first.discard(); second.discard(); }
    }
    private static void apply(MapEditorService editor, ServerPlayer player, MapEditorAction action) {
        var view = editor.status(player.getUUID()); editor.applyAction(player, view.sessionId(), view.draftRevision(), action);
    }
}
