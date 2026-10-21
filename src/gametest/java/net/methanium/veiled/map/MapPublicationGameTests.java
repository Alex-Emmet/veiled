package net.methanium.veiled.map;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.acoustic.*;
import net.methanium.veiled.server.ServerNextTickQueue;
import net.methanium.veiled.world.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;

public final class MapPublicationGameTests {
    @GameTest
    public void validTopologyPublishesAllRevisionArtifacts(GameTestHelper helper) { save(helper, "valid"); }

    @GameTest
    public void sharedHouseRoomRejectsPublication(GameTestHelper helper) { save(helper, "invalid"); }

    @GameTest
    public void changedBlocksRejectCompiledSave(GameTestHelper helper) { save(helper, "blocks"); }

    @GameTest
    public void changedDefinitionRejectsCompiledSave(GameTestHelper helper) { save(helper, "definition"); }

    @GameTest
    public void initiatorDepartureDoesNotCancelWorkspacePublication(GameTestHelper helper) { save(helper, "disconnect"); }

    private static void save(GameTestHelper helper, String scenario) {
        var player = helper.makeMockServerPlayerInLevel();
        String id = "publication_" + UUID.randomUUID().toString().replace("-", "");
        var root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
        var templates = new WorldTemplateStore(root.resolve("templates"));
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var repository = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService());
        var runtimes = new EditorRuntimeRegistry();
        var admin = new MapAdministrationService(new MapEditorService(repository, runtimes), () -> true);
        var compiled = new CompletableFuture<AcousticTopology>();
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> switch (method.getName()) {
                case "submitArtifact" -> java.lang.reflect.InvocationHandler.invokeDefault(proxy, method, arguments);
                case "compileEditorAcoustics" -> compiled;
                case "publishEditorWorldAsync" -> {
                    var source = Files.createDirectories(root.resolve("source/region"));
                    Files.writeString(source.resolve("r.0.0.mca"), "region");
                    templates.publish(id, 1, source.getParent(), "minecraft:overworld");
                    yield CompletableFuture.completedFuture(null);
                }
                case "publishCompiledAcoustics" -> null;
                case "publishMatchTemplateAsync" -> {
                    templates.matchVariants().publish(id, 1, root.resolve("source"), "minecraft:overworld");
                    yield CompletableFuture.completedFuture(null);
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });
        var house = new PositionRegion(.5, 100, .5, 0, 0, 1);
        var slots = scenario.equals("invalid") ? List.of(new PlayerSlot(house, house), new PlayerSlot(house, house))
            : List.of(new PlayerSlot(house, house));
        var definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id, new CircularPlayArea(0, 0, 3),
            new VerticalPlayBounds(90, 110), house, slots, List.of(house), net.methanium.veiled.config.GameConfigs.standard(), 1,
            new PositionRegion(0, 100, 0, 0, 0, 3));
        var runtime = new RuntimeMap(definition, id, helper.getLevel(), WorldPurpose.EDIT);
        runtimes.bind(player.getUUID(), runtime);
        admin.create(player, MapDraft.from(definition));
        var anchor = BlockPos.containing(house.x(), house.y(), house.z());
        for (var pos : BlockPos.betweenClosed(anchor.offset(-1, -1, -1), anchor.offset(1, 2, 1)))
            helper.getLevel().setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        helper.getLevel().setBlockAndUpdate(anchor, Blocks.AIR.defaultBlockState());
        helper.getLevel().setBlockAndUpdate(anchor.above(), Blocks.AIR.defaultBlockState());
        var compiler = new AcousticCompilationJob(helper.getLevel(), definition, Runnable::run, true);
        while (!compiler.future().isDone()) compiler.step(new AcousticCompilationBudget(1000, 1_000_000_000));
        var controller = new MapEditorWorldController(helper.getLevel().getServer(), new ServerNextTickQueue(), admin,
            repository, worlds, new MapRevisionCommitter(worlds, artifacts, new MapSaveTransactionStore(root.resolve("transactions"))), runtimes);
        var saved = controller.checkpoint(player, definition);
        helper.assertTrue(controller.hasPendingSave(player.getUUID()), "Save must remain pending during compilation");
        try {
            controller.checkpoint(player, definition);
            helper.fail("A second save was accepted");
        } catch (net.methanium.veiled.server.VeiledOperationException expected) {}
        if (scenario.equals("blocks")) runtimes.markWorldChanged(player.getUUID());
        if (scenario.equals("definition")) {
            try {
                admin.setDisplayName(player, "Changed");
                helper.fail("A protected save accepted a document mutation");
            } catch (net.methanium.veiled.server.VeiledOperationException expected) {}
        }
        if (scenario.equals("disconnect")) {
            controller.deferDisconnected(player.getUUID());
            helper.assertFalse(admin.hasActiveSession(player.getUUID()), "Disconnect must detach the requester");
            helper.assertTrue(admin.hasActiveSessions(), "An in-flight workspace must keep match start and incompatible operations blocked");
        }
        compiled.complete(compiler.future().join());
        saved.whenComplete((ignored, failure) -> helper.runAfterDelay(1, () -> {
            boolean valid = scenario.equals("valid") || scenario.equals("definition") || scenario.equals("disconnect");
            helper.assertTrue((failure == null) == valid, "Only a valid unchanged topology may publish: " + failure);
            helper.assertTrue(templates.exists(id, 1) == valid, "Template publication must match save success");
            helper.assertTrue(artifacts.exists(id, 1) == valid, "Acoustic publication must match save success");
            helper.assertTrue(artifacts.navigationArtifacts().exists(id, 1) == valid, "Navigation publication must match save success");
            helper.assertTrue(templates.matchVariants().exists(id, 1) == valid, "Match template publication must match save success");
            helper.assertTrue((repository.get(id) != null) == valid, "Map definition must commit only after validation");
            helper.assertFalse(controller.hasPendingSave(player.getUUID()), "Completed saves must clear pending state");
            admin.cancel(player);
            runtimes.remove(player.getUUID());
            runtimes.released(runtime);
            player.discard();
            helper.succeed();
        }));
    }
}
