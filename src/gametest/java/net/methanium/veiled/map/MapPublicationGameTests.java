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

    @GameTest
    public void malformedDoorDiagnosticsBelongToWorkspaceRevisions(GameTestHelper helper) { save(helper, "malformed"); }

    @GameTest
    public void cartographyAndSettingsReusePublishedGeometry(GameTestHelper helper) { save(helper, "metadata"); }

    private static void save(GameTestHelper helper, String scenario) {
        var player = helper.makeMockServerPlayerInLevel();
        boolean malformed = scenario.equals("malformed");
        var collaborator = malformed ? helper.makeMockServerPlayerInLevel() : null;
        String id = "publication_" + UUID.randomUUID().toString().replace("-", "");
        var root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
        var templates = new WorldTemplateStore(root.resolve("templates"));
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var repository = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService());
        var runtimes = new EditorRuntimeRegistry();
        var admin = new MapAdministrationService(new MapEditorService(repository, runtimes), () -> true);
        var compiled = new java.util.concurrent.atomic.AtomicReference<>(new CompletableFuture<AcousticTopology>());
        var compilations = new java.util.concurrent.atomic.AtomicInteger();
        var copies = new java.util.concurrent.atomic.AtomicInteger();
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> switch (method.getName()) {
                case "submitArtifact" -> java.lang.reflect.InvocationHandler.invokeDefault(proxy, method, arguments);
                case "compileEditorAcoustics" -> { compilations.incrementAndGet(); yield compiled.get(); }
                case "hasCompiledAcoustics" -> {
                    var map = (MapDefinition) arguments[0];
                    yield artifacts.exists(map.worldTemplateId(), map.artifactRevision());
                }
                case "publishEditorWorldAsync" -> {
                    copies.incrementAndGet();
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
        var secondHouse = new PositionRegion(2.5, 100, .5, 0, 0, 1);
        var slots = malformed ? List.of(new PlayerSlot(house, house), new PlayerSlot(secondHouse, secondHouse))
            : scenario.equals("invalid") ? List.of(new PlayerSlot(house, house), new PlayerSlot(house, house))
            : List.of(new PlayerSlot(house, house));
        var definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id, new CircularPlayArea(0, 0, malformed ? 5 : 3),
            new VerticalPlayBounds(90, 110), house, slots, List.of(house), net.methanium.veiled.config.GameConfigs.standard(), 1,
            new PositionRegion(0, 100, 0, 0, 0, malformed ? 5 : 3));
        var runtime = new RuntimeMap(definition, id, helper.getLevel(), WorldPurpose.EDIT);
        runtimes.bind(player.getUUID(), runtime);
        admin.create(player, MapDraft.from(definition));
        if (collaborator != null) {
            runtimes.bind(collaborator.getUUID(), runtime);
            admin.edit(collaborator, id);
        }
        var anchor = BlockPos.containing(house.x(), house.y(), house.z());
        for (var pos : BlockPos.betweenClosed(anchor.offset(-1, -1, -1), anchor.offset(1, 2, 1)))
            helper.getLevel().setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        helper.getLevel().setBlockAndUpdate(anchor, Blocks.AIR.defaultBlockState());
        helper.getLevel().setBlockAndUpdate(anchor.above(), Blocks.AIR.defaultBlockState());
        var door = anchor.east();
        if (malformed) {
            for (var pos : BlockPos.betweenClosed(anchor.offset(1, -1, -1), anchor.offset(3, 2, 1)))
                helper.getLevel().setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            helper.getLevel().setBlockAndUpdate(anchor.east(2), Blocks.AIR.defaultBlockState());
            helper.getLevel().setBlockAndUpdate(anchor.east(2).above(), Blocks.AIR.defaultBlockState());
            var lower = Blocks.OAK_DOOR.defaultBlockState().setValue(net.minecraft.world.level.block.DoorBlock.FACING,
                net.minecraft.core.Direction.EAST);
            helper.getLevel().setBlock(door, lower, 18);
            helper.getLevel().setBlock(door.above(), lower.setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER)
                .setValue(net.minecraft.world.level.block.DoorBlock.HINGE,
                    net.minecraft.world.level.block.state.properties.DoorHingeSide.RIGHT), 18);
        }
        var compiler = new AcousticCompilationJob(helper.getLevel(), definition, Runnable::run, true).validateForPublication(true);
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
        compiler.future().whenComplete((topology, failure) -> {
            if (failure == null) compiled.get().complete(topology);
            else compiled.get().completeExceptionally(failure);
        });
        saved.whenComplete((ignored, failure) -> helper.runAfterDelay(1, () -> {
            boolean valid = scenario.equals("valid") || scenario.equals("definition") || scenario.equals("disconnect") || scenario.equals("metadata");
            helper.assertTrue((failure == null) == valid, "Only a valid unchanged topology may publish: " + failure);
            helper.assertTrue(templates.exists(id, 1) == valid, "Template publication must match save success");
            helper.assertTrue(artifacts.exists(id, 1) == valid, "Acoustic publication must match save success");
            helper.assertTrue(artifacts.navigationArtifacts().exists(id, 1) == valid, "Navigation publication must match save success");
            helper.assertTrue(templates.matchVariants().exists(id, 1) == valid, "Match template publication must match save success");
            helper.assertTrue((repository.get(id) != null) == valid, "Map definition must commit only after validation");
            helper.assertFalse(controller.hasPendingSave(player.getUUID()), "Completed saves must clear pending state");
            if (scenario.equals("metadata")) {
                admin.applyAction(player, admin.status(player.getUUID()).sessionId(), admin.status(player.getUUID()).draftRevision(), new MapEditorAction.CreateMap());
                admin.setDisplayName(player, "Updated cartography");
                var defaults = net.methanium.veiled.config.GameConfigBuilder.from(definition.gameDefaults());
                defaults.morningTicks += 20;
                admin.setGameDefaults(player, defaults.build());
                controller.checkpoint(player, admin.prepareSave(player)).thenComposeAsync(nothing -> {
                    helper.assertTrue(repository.require(id).artifactRevision() == 1, "Cartography save replaced the artifact reference");
                    admin.setDisplayName(player, "Draft settings");
                    return controller.checkpointDraft(player, admin.prepareDraftSave(player));
                }, helper.getLevel().getServer()).thenComposeAsync(nothing -> {
                    helper.assertTrue(repository.getEditable(id).revision() == 3 && repository.getEditable(id).artifactRevision() == 1,
                        "Metadata draft must advance its revision and reuse the original world");
                    return controller.checkpoint(player, admin.prepareSave(player));
                }, helper.getLevel().getServer()).whenComplete((nothing, metadataFailure) -> helper.runAfterDelay(1, () -> {
                    helper.assertTrue(metadataFailure == null, "Metadata save failed: " + metadataFailure);
                    helper.assertTrue(repository.require(id).revision() == 4 && repository.require(id).artifactRevision() == 1,
                        "Publishing a metadata draft did not preserve artifact reuse");
                    helper.assertTrue(compilations.get() == 1 && copies.get() == 1, "Metadata edits compiled or copied the world");
                    helper.assertFalse(templates.exists(id, 2) || templates.exists(id, 3) || templates.exists(id, 4), "Metadata saves created world copies");
                    helper.assertTrue(artifacts.navigationArtifacts().exists(id, 1), "Metadata save lost existing navigation");
                    compiled.set(new CompletableFuture<>());
                    runtimes.markWorldChanged(player.getUUID());
                    var changedWorld = controller.checkpoint(player, admin.prepareSave(player));
                    helper.assertTrue(compilations.get() == 2 && !changedWorld.isDone(), "Block changes must still compile geometry");
                    compiled.get().completeExceptionally(new IllegalStateException("Stop after verifying full-save selection"));
                    changedWorld.whenComplete((unused, expectedFailure) -> helper.runAfterDelay(1, () -> {
                        helper.assertTrue(expectedFailure != null && repository.require(id).revision() == 4, "Failed geometry save changed metadata");
                        admin.cancel(player); runtimes.remove(player.getUUID()); runtimes.released(runtime); player.discard();
                        helper.succeed();
                    }));
                }));
                return;
            }
            if (malformed) {
                var cause = net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(failure);
                helper.assertTrue(cause instanceof net.methanium.veiled.map.validation.MapCompilationException, "Expected a typed compiler failure");
                var issue = ((net.methanium.veiled.map.validation.MapCompilationException) cause).issues().getFirst();
                helper.assertTrue(issue.code().equals("map.acoustic.malformed_door"), "Expected malformed door issue");
                helper.assertTrue(issue.location().equals(net.methanium.veiled.map.validation.IssueLocation.from(door)), "Compiler lost door coordinates");
                helper.assertTrue(admin.status(player.getUUID()).validation().issues().contains(issue), "Initiator has no compilation diagnostic");
                helper.assertTrue(admin.status(collaborator.getUUID()).validation().issues().contains(issue), "Collaborator has no compilation diagnostic");
                helper.assertTrue(admin.workspaceFor(player.getUUID()).state() == MapEditorWorkspace.State.READY, "Workspace must be editable after failure");
                helper.getLevel().setBlockAndUpdate(door.above(), Blocks.STONE.defaultBlockState());
                helper.getLevel().setBlockAndUpdate(door, Blocks.STONE.defaultBlockState());
                runtimes.markWorldChanged(player.getUUID());
                helper.assertFalse(admin.status(player.getUUID()).validation().issues().contains(issue), "Old diagnostic survived a world revision change");
                compiled.set(new CompletableFuture<>());
                var retry = controller.checkpoint(player, definition);
                var corrected = new AcousticCompilationJob(helper.getLevel(), definition, Runnable::run, true).validateForPublication(true);
                while (!corrected.future().isDone()) corrected.step(new AcousticCompilationBudget(1000, 1_000_000_000));
                compiled.get().complete(corrected.future().join());
                retry.whenComplete((result, retryFailure) -> helper.runAfterDelay(1, () -> {
                    helper.assertTrue(retryFailure == null, "Corrected geometry did not publish: " + retryFailure);
                    helper.assertTrue(repository.get(id) != null && artifacts.exists(id, 1) && templates.exists(id, 1), "Successful retry must commit artifacts");
                    helper.assertFalse(admin.status(collaborator.getUUID()).validation().issues().contains(issue), "Success retained obsolete compilation error");
                    admin.cancel(collaborator); runtimes.remove(collaborator.getUUID()); collaborator.discard();
                    admin.cancel(player); runtimes.remove(player.getUUID()); runtimes.released(runtime); player.discard();
                    helper.succeed();
                }));
                return;
            }
            admin.cancel(player);
            runtimes.remove(player.getUUID());
            runtimes.released(runtime);
            player.discard();
            helper.succeed();
        }));
    }
}
