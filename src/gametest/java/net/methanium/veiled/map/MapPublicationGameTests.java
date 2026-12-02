package net.methanium.veiled.map;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.authoring.MapEditorService;
import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.methanium.veiled.map.authoring.diagnostic.ValidationPass;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapRevisionCommitter;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.EditorWorldMutationTracker;
import net.methanium.veiled.map.runtime.MapEditorWorldController;
import net.methanium.veiled.map.runtime.RuntimeMap;

import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftDynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftServerLevelLifecycle;

import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationBudget;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationCoordinator;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.PagedAcousticFile;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode;

import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.server.runtime.ServerNextTickQueue;
import net.methanium.veiled.infrastructure.world.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.Items;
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

    @GameTest(maxTicks = 80)
    public void malformedDoorDiagnosticsBelongToWorkspaceRevisions(GameTestHelper helper) { save(helper, "malformed"); }

    @GameTest
    public void untrackedContentForcesFreshCheckpointAfterMetadataEdit(GameTestHelper helper) { save(helper, "metadata"); }

    @GameTest
    public void invalidCartographyWorkerReportBlocksPublication(GameTestHelper helper) { save(helper, "cartography_invalid"); }

    @GameTest
    public void staleCartographyWorkerReportCannotAuthorizePublication(GameTestHelper helper) { save(helper, "cartography_stale"); }

    @GameTest(maxTicks = 50000)
    public void editorEntityChangesAdvanceContentAndSurviveSnapshot(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        String id = "entities_" + UUID.randomUUID().toString().replace("-", "");
        var root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
        var templates = new WorldTemplateStore(root.resolve("templates"));
        var backend = new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server),
            templates, root.resolve("runtime"));
        var level = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), id);
        level.setChunkForced(0, 0, true);
        var draft = new MapDraft(id, id, id, new CircularPlayArea(0, 0, 8));
        var runtime = new RuntimeMap(draft.build(), id, level, WorldPurpose.EDIT);
        var runtimes = new EditorRuntimeRegistry();
        var editor = UUID.randomUUID();
        runtimes.bind(editor, runtime);
        var workspace = new MapEditorWorkspace(UUID.randomUUID(), new net.methanium.veiled.map.authoring.MapEditorDocument(draft));
        workspace.ready(runtime);

        var chestPosition = new BlockPos(2, 100, 2);
        var stand = new ArmorStand(level, 0.5, 100, 0.5);
        stand.setNoGravity(true);
        var geometry = EditorWorldMutationTracker.geometry(level);
        long[] geometryRevision = {0};
        long[] baseline = {0};
        String reopenedId = id + "_reopened";
        net.minecraft.server.level.ServerLevel[] reopened = {null};
        helper.startSequence().thenWaitUntil(() -> {
            helper.assertTrue(level.getChunkSource().getChunkNow(0, 0) != null, "Waiting for the editor chunk");
        }).thenExecute(() -> {
            level.setBlockAndUpdate(chestPosition, Blocks.CHEST.defaultBlockState());
            workspace.markSaved(1, runtimes.worldRevision(runtime));
            geometryRevision[0] = geometry.dirty.revision();
            helper.assertTrue(level.addFreshEntity(stand), "Could not add an entity to the editor world");
        }).thenWaitUntil(() -> {
            var worldRevision = runtimes.worldRevision(runtime);
            helper.assertTrue(workspace.hasWorldChanges(worldRevision), "Entity-only changes should make the world dirty");
            helper.assertTrue(workspace.hasUnsavedChanges(worldRevision), "Entity-only changes should admit a checkpoint");
        }).thenExecute(() -> {
            baseline[0] = runtimes.worldRevision(runtime);
            EditorWorldMutationTracker.protect(level);
        }).thenExecuteAfter(2, () -> {
            try {
                helper.assertTrue(runtimes.worldRevision(runtime) == baseline[0], "Protected ticks changed the saved-content revision");
            } finally {
                EditorWorldMutationTracker.unprotect(level);
            }
            stand.setCustomName(Component.literal("Saved entity"));
        }).thenWaitUntil(() -> {
            helper.assertTrue(runtimes.worldRevision(runtime) > baseline[0], "Waiting for edited entity data to invalidate the baseline");
        }).thenExecute(() -> {
            var chest = (net.minecraft.world.level.block.entity.ChestBlockEntity) level.getBlockEntity(chestPosition);
            long beforeInventory = runtimes.worldRevision(runtime);
            chest.setItem(0, new net.minecraft.world.item.ItemStack(Items.DIAMOND));
            chest.setChanged();
            helper.assertTrue(runtimes.worldRevision(runtime) > beforeInventory, "Inventory edit did not advance content");
            helper.assertTrue(geometry.dirty.revision() == geometryRevision[0], "Content changes invalidated block geometry");

            var snapshot = backend.publishTemplateRevisionAsync(id, 1, id);
            server.managedBlock(() -> {
                backend.tick();
                return snapshot.isDone();
            });
            snapshot.join();
            reopened[0] = backend.cloneWorld(new WorldSource.Template(id, 1, true), reopenedId);
            reopened[0].setChunkForced(0, 0, true);
        }).thenWaitUntil(() -> {
            var saved = reopened[0].getEntity(stand.getUUID());
            helper.assertTrue(saved != null, "Waiting for the saved entity to load after reopening");
            helper.assertTrue(Component.literal("Saved entity").equals(saved.getCustomName()), "Saved entity data changed while reopening");
            var chest = reopened[0].getBlockEntity(chestPosition);
            helper.assertTrue(chest instanceof net.minecraft.world.level.block.entity.ChestBlockEntity container
                && container.getItem(0).is(Items.DIAMOND), "Chest inventory was not persisted in the copied world");
        }).thenExecute(() -> {
            runtimes.remove(editor);
            runtimes.released(runtime);
            backend.deleteWorld(reopenedId);
            backend.deleteWorld(id);
            backend.shutdown();
        }).thenSucceed();
    }

    private static void save(GameTestHelper helper, String scenario) {
        var player = helper.makeMockServerPlayerInLevel();
        var server = helper.getLevel().getServer();
        boolean malformed = scenario.equals("malformed");
        boolean cartographyProbe = scenario.startsWith("cartography_");
        var collaborator = malformed ? helper.makeMockServerPlayerInLevel() : null;
        String id = "publication_" + UUID.randomUUID().toString().replace("-", "");
        var root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
        var templates = new WorldTemplateStore(root.resolve("templates"));
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var repository = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService());
        var runtimes = new EditorRuntimeRegistry();
        var admin = new MapAdministrationService(new MapEditorService(repository, runtimes), () -> true);
        var compiled = new java.util.concurrent.atomic.AtomicReference<>(new CompletableFuture<net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult>());
        var compilations = new java.util.concurrent.atomic.AtomicInteger();
        var copies = new java.util.concurrent.atomic.AtomicInteger();
        var releaseValidation = new CompletableFuture<Void>();
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> switch (method.getName()) {
                case "submitArtifact" -> {
                    if (cartographyProbe && arguments[0] == PerformanceStage.MAP_EDITOR_VALIDATE) {
                        var validation = (java.util.concurrent.Callable<?>) arguments[1];
                        yield releaseValidation.thenApplyAsync(ignored -> {
                            if (server.isSameThread()) throw new AssertionError("Cartography validation ran on the server thread");
                            try { return validation.call(); }
                            catch (Exception failure) { throw new java.util.concurrent.CompletionException(failure); }
                        });
                    }
                    try { yield CompletableFuture.completedFuture(((java.util.concurrent.Callable<?>) arguments[1]).call()); }
                    catch (Exception failure) { yield CompletableFuture.failedFuture(failure); }
                }
                case "compileEditorAcoustics" -> { compilations.incrementAndGet(); yield compiled.get(); }
                case "hasCompiledAcoustics" -> {
                    var map = (MapDefinition) arguments[0];
                    yield artifacts.exists(map.worldTemplateId(), map.artifactRevision());
                }
                case "hasRuntimeTemplate" -> {
                    var map = (MapDefinition) arguments[0];
                    yield templates.matchVariants().exists(map.worldTemplateId(), map.artifactRevision());
                }
                case "publishEditorWorldAsync" -> {
                    copies.incrementAndGet();
                    var source = Files.createDirectories(root.resolve("source/region"));
                    Files.writeString(source.resolve("r.0.0.mca"), "region");
                    templates.publish(id, ((MapDefinition) arguments[1]).artifactRevision(), source.getParent(), "minecraft:overworld");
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
            new VerticalPlayBounds(90, 110), house, slots, List.of(house), net.methanium.veiled.config.model.GameConfigs.standard(), 1,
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
        var storage = new net.methanium.veiled.map.persistence.MapStorageCoordinator();
        var controller = new MapEditorWorldController(server, new ServerNextTickQueue(), admin,
            repository, worlds, new MapRevisionCommitter(worlds, artifacts, new MapSaveTransactionStore(root.resolve("transactions")),
                storage, server, (reservation, mapId) -> CompletableFuture.completedFuture(false),
                net.methanium.veiled.map.publication.PublicationFaultInjector.NONE), runtimes);
        helper.onEachTick(() -> admin.advanceWorldValidation(new WorldWorkBudget(() -> 0L, 1, 1, 1)));
        Runnable finish = () -> {
            storage.close();
            admin.cancel(player);
            runtimes.remove(player.getUUID());
            runtimes.released(runtime);
            player.discard();
            helper.succeed();
        };
        if (cartographyProbe) {
            var stale = scenario.equals("cartography_stale");
            var document = admin.workspaceFor(player.getUUID()).document();
            var status = admin.status(player.getUUID());
            admin.applyAction(player, status.sessionId(), status.draftRevision(), new MapEditorAction.CreateMap());
            if (!stale) removeCartographyBase(document);
            var saved = controller.checkpoint(player, admin.prepareDraftSave(player));
            helper.assertTrue(controller.hasPendingSave(player.getUUID()) && !saved.isDone(), "Save did not await worker validation");
            helper.assertFalse(admin.status(player.getUUID()).evidence().completed().containsKey(ValidationPass.CARTOGRAPHY),
                "Unvalidated cartography already has a completion stamp");
            if (stale) removeCartographyBase(document);
            releaseValidation.complete(null);
            saved.whenComplete((ignored, failure) -> helper.runAfterDelay(1, () -> {
                var cause = net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(failure);
                var expected = stale ? "error.veiled.map.definition_changed_save_again" : "error.veiled.map.publish_blocked";
                helper.assertTrue(cause instanceof VeiledOperationException operation
                    && operation.translationKey().orElseThrow().equals(expected), "Unexpected cartography save result: " + cause);
                helper.assertTrue(compilations.get() == 0 && repository.get(id) == null, "Cartography validation allowed publication");
                var validated = admin.status(player.getUUID());
                helper.assertTrue(validated.evidence().completed().containsKey(ValidationPass.CARTOGRAPHY) != stale,
                    "Cartography completion was assigned to the wrong revision");
                helper.assertTrue(validated.validation().issues().stream().anyMatch(issue -> issue.code().equals("cartography.base")) != stale,
                    "Cartography semantic diagnostics did not match the current revision");
                finish.run();
            }));
            return;
        }
        var compiler = new AcousticCompilationCoordinator(new AcousticCompilationBudget(1000, 1_000_000_000), Runnable::run,
            NavigationPublicationMode.REQUIRED, artifacts.navigationArtifacts(), artifacts);
        var compilation = compiler.submit(AcousticCompilationKey.publication(id, definition.revision(), 0), helper.getLevel(), definition);
        while (!compilation.isDone()) compiler.tick();
        var saved = controller.checkpoint(player, definition);
        helper.assertTrue(controller.hasPendingSave(player.getUUID()), "Save must remain pending during compilation");
        try {
            controller.checkpoint(player, definition);
            helper.fail("A second save was accepted");
        } catch (net.methanium.veiled.server.runtime.VeiledOperationException expected) {}
        if (scenario.equals("definition")) {
            try {
                admin.setDisplayName(player, "Changed");
                helper.fail("A protected save accepted a document mutation");
            } catch (net.methanium.veiled.server.runtime.VeiledOperationException expected) {}
        }
        if (scenario.equals("disconnect")) {
            controller.deferDisconnected(player.getUUID());
            helper.assertFalse(admin.hasActiveSession(player.getUUID()), "Disconnect must detach the requester");
            helper.assertTrue(admin.hasActiveSessions(), "An in-flight workspace must keep match start and incompatible operations blocked");
        }
        Runnable finishCompilation = () -> compilation.whenComplete((topology, failure) -> {
            if (failure == null) compiled.get().complete(topology);
            else compiled.get().completeExceptionally(failure);
        });
        if (scenario.equals("blocks")) {
            helper.startSequence().thenWaitUntil(() -> helper.assertTrue(compilations.get() == 1 || saved.isDone(),
                "Publication is still validating terrain")).thenExecute(() -> {
                    helper.assertTrue(compilations.get() == 1 && !saved.isDone(), "Publication did not reach compilation");
                    runtimes.markWorldChanged(player.getUUID());
                    finishCompilation.run();
                });
        } else {
            finishCompilation.run();
        }
        saved.whenComplete((ignored, failure) -> helper.runAfterDelay(1, () -> {
            boolean valid = scenario.equals("valid") || scenario.equals("definition") || scenario.equals("disconnect") || scenario.equals("metadata");
            helper.assertTrue((failure == null) == valid, "Only a valid unchanged topology may publish: " + failure);
            helper.assertTrue(templates.exists(id, 1) == valid, "Template publication must match save success");
            helper.assertTrue(artifacts.exists(id, 1) == valid, "Acoustic publication must match save success");
            if (valid) {
                try (var topology = artifacts.load(id, 1, new net.methanium.veiled.infrastructure.world.storage.IoCancellation())) {
                    helper.assertTrue(AcousticArtifactStore.format(artifacts.path(id, 1)) == PagedAcousticFile.FORMAT_VERSION,
                        "Publication must adopt the paged acoustic artifact");
                    helper.assertTrue(topology.requiresNavigation() && topology.requiresMatchTemplate(),
                        "Paged acoustics must retain the published navigation and template requirements");
                } catch (java.io.IOException failureToRead) { throw new java.io.UncheckedIOException(failureToRead); }
            }
            helper.assertTrue(artifacts.navigationArtifacts().exists(id, 1) == valid, "Navigation publication must match save success");
            helper.assertTrue(templates.matchVariants().exists(id, 1) == valid, "Match template publication must match save success");
            helper.assertTrue((repository.get(id) != null) == valid, "Map definition must commit only after validation");
            helper.assertFalse(controller.hasPendingSave(player.getUUID()), "Completed saves must clear pending state");
            if (scenario.equals("metadata")) {
                admin.applyAction(player, admin.status(player.getUUID()).sessionId(), admin.status(player.getUUID()).draftRevision(), new MapEditorAction.CreateMap());
                admin.setDisplayName(player, "Updated cartography");
                var defaults = net.methanium.veiled.config.model.GameConfigBuilder.from(definition.gameDefaults());
                defaults.morningTicks += 20;
                admin.setGameDefaults(player, defaults.build());
                var draft = controller.checkpointDraft(player, admin.prepareDraftSave(player));
                server.managedBlock(draft::isDone);
                draft.join();
                var storedDraft = repository.getEditable(id);
                helper.assertTrue(storedDraft.revision() == 2 && storedDraft.artifactRevision() == storedDraft.revision(),
                    "Unknown content coverage must produce a new draft snapshot");
                helper.assertTrue(compilations.get() == 1 && copies.get() == 2 && templates.exists(id, storedDraft.artifactRevision()),
                    "Draft checkpoint did not copy the edited world");
                helper.assertTrue(repository.require(id).revision() == 1 && artifacts.navigationArtifacts().exists(id, 1),
                    "Draft checkpoint changed published map artifacts");

                compiled.set(new CompletableFuture<>());
                var published = controller.checkpoint(player, admin.prepareDraftSave(player));
                helper.startSequence().thenWaitUntil(() -> helper.assertTrue(compilations.get() == 2 || published.isDone(),
                    "Publication is still validating terrain")).thenExecute(() -> {
                        helper.assertTrue(compilations.get() == 2 && !published.isDone(),
                            "Publication must compile with unverified world content");
                        compiled.get().completeExceptionally(new IllegalStateException("Stop after verifying full-save selection"));
                        server.managedBlock(published::isDone);
                        helper.assertTrue(published.isCompletedExceptionally() && repository.require(id).revision() == 1,
                            "Failed geometry save changed the published definition");
                        finish.run();
                    });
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
                var corrected = compiler.submit(AcousticCompilationKey.publication(id, definition.revision(), 1), helper.getLevel(), definition);
                while (!corrected.isDone()) compiler.tick();
                compiled.get().complete(corrected.join());
                retry.whenComplete((result, retryFailure) -> helper.runAfterDelay(1, () -> {
                    helper.assertTrue(retryFailure == null, "Corrected geometry did not publish: " + retryFailure);
                    helper.assertTrue(repository.get(id) != null && artifacts.exists(id, 1) && templates.exists(id, 1), "Successful retry must commit artifacts");
                    helper.assertFalse(admin.status(collaborator.getUUID()).validation().issues().contains(issue), "Success retained obsolete compilation error");
                    admin.cancel(collaborator); runtimes.remove(collaborator.getUUID()); collaborator.discard();
                    finish.run();
                }));
                return;
            }
            finish.run();
        }));
    }

    private static void removeCartographyBase(net.methanium.veiled.map.authoring.MapEditorDocument document) {
        document.mutate(draft -> {
            var book = draft.cartography();
            draft.setCartography(new CartographyDefinition("missing", book.automaticPageSelection(), book.fallback(), book.pages(), book.palette()));
        });
    }
}
