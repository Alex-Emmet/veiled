package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.methanium.veiled.infrastructure.acoustic.geometry.PublishedAcousticGeometry;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticClassifier;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticSearchMode;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.methanium.veiled.config.model.MatchEndAudioSettings;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot;
import net.methanium.veiled.infrastructure.world.RuntimeBackendGameTestFixture;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.preparation.WorldPreparationService;
import net.methanium.veiled.server.spatial.VoiceRoutingRegistry;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.methanium.veiled.infrastructure.voice.VeiledVoiceRouting;
import net.minecraft.world.phys.Vec3;

public final class AcousticRuntimeGameTests {
    @GameTest
    public void lobbyInitializesPortalObstructionAndRevokesVoiceOnRetirement(GameTestHelper helper) {
        var level = helper.getLevel();
        var door = helper.absolutePos(new BlockPos(2, 2, 1));
        var destination = door.east();
        var topology = openDoorCorridor(level, door.west(), door, destination);
        var registry = VoiceRoutingRegistry.forServer(level.getServer());
        var context = net.methanium.veiled.spatial.SpatialContextId.create();
        var speaker = playerAt(helper, door.west());
        var listener = playerAt(helper, destination);

        try (var voice = registry.open(context)) {
            var runtime = AcousticRuntime.forLobby(level, topology, AcousticSearchMode.SYNCHRONOUS_INDEXED,
                Runnable::run, context, voice.sink());
            try {
                var required = java.util.stream.Stream.of(door.west(), door, destination)
                    .map(pos -> ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4)).distinct().iterator();
                helper.assertFalse(runtime.portalState(door).valid(), "Portal state must wait for required membership");
                helper.assertTrue(runtime.prepareMembership(required), "The required lobby chunks must prepare before admission");
                helper.assertTrue(runtime.portalState(door).valid(), "Portal state must be initialized before scene admission");
                runtime.tick(List.of(speaker, listener), AcousticMode.DAY);
                helper.assertTrue(registry.snapshot().proximity(speaker, listener) == SpatialVoiceSnapshot.Decision.ALLOW,
                    "Occupants can hear each other through the initialized open portal");

                var open = level.getBlockState(door);
                var closed = open.setValue(BlockStateProperties.OPEN, false);
                runtime.blockChanging(door);
                helper.assertTrue(registry.snapshot().proximity(speaker, listener) == SpatialVoiceSnapshot.Decision.DENY,
                    "A pending door closure must revoke routing before the block changes");
                level.setBlock(door, closed, 2);
                runtime.tick(List.of(speaker, listener), AcousticMode.DAY);
                var expected = net.methanium.veiled.infrastructure.acoustic.runtime.PortalRuntimeState.read(
                    topology.portalAt(door), closed);
                helper.assertTrue(runtime.portalState(door).equals(expected),
                    "The lobby must observe portal obstruction after admission");

                voice.close();
                helper.assertTrue(registry.snapshot().proximity(speaker, listener) == SpatialVoiceSnapshot.Decision.DENY,
                    "Revoking the scene lease must block voice immediately");
            } finally {
                runtime.release();
            }
        } finally {
            disconnectPlayers(registry, speaker, listener);
        }
        helper.succeed();
    }

    static void disconnectPlayers(VoiceRoutingRegistry registry, ServerPlayer... players) {
        for (var player : players) {
            registry.disconnect(player);
            player.discard();
        }
    }

    @GameTest
    public void portableLanternPreservesAcousticCellType(GameTestHelper helper) {
        var air = Blocks.AIR.defaultBlockState();
        var lantern = net.methanium.veiled.block.VeiledBlocks.LANTERN.defaultBlockState();
        var classifier = new AcousticClassifier();
        helper.assertTrue(classifier.classify(lantern) == AcousticCellType.AIR, "Portable lantern must classify as air");
        helper.assertTrue(net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMutationImpact.classify(air, lantern)
            == net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMutationImpact.Impact.NONE,
            "Lantern placement must preserve acoustic geometry");
        helper.assertTrue(net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMutationImpact.classify(lantern, air)
            == net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMutationImpact.Impact.NONE,
            "Lantern removal must preserve acoustic geometry");
        helper.succeed();
    }

    @GameTest
    public void devicesFollowDoorStateAndDiscardStaleEndpointFields(GameTestHelper helper) {
        var level = helper.getLevel();
        var door = helper.absolutePos(new BlockPos(2, 2, 1));
        var speakerPosition = door.west();
        var devicePosition = door.east();
        var topology = openDoorCorridor(level, speakerPosition, door, devicePosition);
        var open = level.getBlockState(door);
        var worker = new ArrayDeque<Runnable>();
        var runtime = new AcousticRuntime(level, topology, AcousticSearchMode.ASYNCHRONOUS_INDEXED, worker::add);
        var speaker = playerAt(helper, speakerPosition);
        var observers = List.of(playerAt(helper, devicePosition));
        var device = UUID.randomUUID();
        var endpoints = Map.of(device, devicePosition);
        var invalidations = new java.util.concurrent.atomic.AtomicInteger();
        try {
            runtime.tick(List.of(speaker), observers, List.of(), AcousticMode.DAY);
            helper.assertTrue(runtime.deviceAudience(endpoints, invalidations::incrementAndGet).isEmpty(),
                "A missing field cannot authorize a device");
            while (!worker.isEmpty()) worker.removeFirst().run();
            var opened = runtime.deviceAudience(endpoints, invalidations::incrementAndGet).get(device);
            var expected = Set.of(speaker.getUUID());
            helper.assertTrue(opened != null && opened.speakers().equals(expected) && opened.listeners().equals(expected),
                "The open door must carry participant audio in both directions without admitting observers");

            var moved = Map.of(device, speakerPosition);
            helper.assertTrue(runtime.deviceAudience(moved, invalidations::incrementAndGet).isEmpty(),
                "Moving the device must request a different field");
            while (!worker.isEmpty()) worker.removeFirst().run();
            level.setBlock(door, open.setValue(BlockStateProperties.OPEN, false), 2);
            helper.assertTrue(invalidations.get() == 1, "Closing the door must immediately revoke the published device routes");
            helper.assertTrue(runtime.deviceAudience(endpoints, invalidations::incrementAndGet).isEmpty(),
                "The completed old field must remain unavailable before sampling the new door state");

            runtime.tick(List.of(speaker), observers, List.of(), AcousticMode.DAY);
            runtime.deviceAudience(endpoints, invalidations::incrementAndGet);
            while (!worker.isEmpty()) worker.removeFirst().run();
            var closed = runtime.deviceAudience(endpoints, invalidations::incrementAndGet).get(device);
            helper.assertTrue(closed != null && closed.speakers().isEmpty() && closed.listeners().isEmpty(),
                "The closed door must block participant device audio in both directions");
        } finally {
            runtime.release();
            disconnectPlayers(VoiceRoutingRegistry.forServer(level.getServer()), speaker, observers.getFirst());
        }
        helper.succeed();
    }

    private static ServerPlayer playerAt(GameTestHelper helper, BlockPos position) {
        var player = helper.makeMockServerPlayerInLevel();
        player.setPos(position.getX() + .5, position.getY(), position.getZ() + .5);
        return player;
    }

    @GameTest(maxTicks = 50000)
    public void chunkUnloadFencesObserverRoutesAndTerminalFields(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var id = "acoustic-routing-" + UUID.randomUUID();
        var backend = RuntimeBackendGameTestFixture.backend(server, RuntimeBackendGameTestFixture.root(id));
        var level = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), id);
        var chunks = new WorldPreparationService();
        helper.onEachTick(() -> chunks.tick(server.getTickCount()));
        var preparation = chunks.prepareRequiredChunks(level, Set.of(ChunkPos.pack(0, 0))).future();
        helper.startSequence().thenWaitUntil(() ->
            helper.assertTrue(preparation.isDone(), "Waiting for acoustic test chunk")).thenExecute(() -> {
                var source = new BlockPos(2, 80, 2);
                var door = source.east();
                var target = door.east();
                var last = target.east(2);
                var topology = openDoorCorridor(level, source, door, last);
                var worker = new ArrayDeque<Runnable>();
                var runtime = new AcousticRuntime(level, topology, AcousticSearchMode.ASYNCHRONOUS_INDEXED, worker::add);
                var speaker = new ServerPlayer(server, level, new com.mojang.authlib.GameProfile(UUID.randomUUID(), "Speaker"), ClientInformation.createDefault());
                var observer = new ServerPlayer(server, level, new com.mojang.authlib.GameProfile(UUID.randomUUID(), "Observer"), ClientInformation.createDefault());
                var extra = new ServerPlayer(server, level, new com.mojang.authlib.GameProfile(UUID.randomUUID(), "Extra"), ClientInformation.createDefault());
                speaker.setPos(source.getX() + .5, source.getY(), source.getZ() + .5);
                observer.setPos(target.getX() + .5, target.getY(), target.getZ() + .5);
                extra.setPos(last.getX() + .5, last.getY(), last.getZ() + .5);

                var chunk = level.getChunkSource().getChunkNow(0, 0);
                var registry = VoiceRoutingRegistry.forServer(server);
                Runnable tick = () -> runtime.tick(List.of(speaker, extra), List.of(observer), List.of(), AcousticMode.DAY);
                Runnable runFields = () -> { while (!worker.isEmpty()) worker.removeFirst().run(); };
                java.util.function.BooleanSupplier audible = () ->
                    registry.snapshot().proximity(speaker, observer) == SpatialVoiceSnapshot.Decision.ALLOW;
                Runnable awaitAudible = () -> {
                    tick.run();
                    runFields.run();
                    helper.assertTrue(audible.getAsBoolean(), "Waiting for current observer fields");
                };
                var sequence = helper.startSequence().thenWaitUntil(awaitAudible);
                for (boolean terminal : new boolean[] {false, true}) {
                    if (terminal) {
                        sequence.thenExecute(() -> {
                            extra.setPos(last.getX() + .5, last.getY(), last.getZ() + .5);
                            runtime.terminal(.5, MatchEndAudioSettings.defaults());
                        }).thenWaitUntil(awaitAudible);
                    }
                    sequence.thenExecute(() -> {
                        extra.setPos(extra.getX() - .9, extra.getY(), extra.getZ());
                        tick.run();
                        helper.assertTrue(!worker.isEmpty(), "A field must be in flight before removal");
                        runFields.run();
                        helper.assertTrue(audible.getAsBoolean(), "The existing route must still be published");
                        ServerChunkEvents.CHUNK_UNLOAD.invoker().onChunkUnload(level, chunk);
                        helper.assertFalse(audible.getAsBoolean(), "Chunk removal must retire the published route immediately");
                        helper.assertFalse(runtime.portalState(door).valid(), "The unloaded portal must be invalid before the next tick");
                        helper.assertTrue(level.getChunkSource().getChunkNow(0, 0) == chunk, "Minecraft still exposes the simulated unloading chunk");
                        ServerChunkEvents.CHUNK_LOAD.invoker().onChunkLoad(level, chunk, false);
                    }).thenExecuteAfter(1, () -> {
                        tick.run();
                        helper.assertFalse(audible.getAsBoolean(), "A queued completion or duplicate load must not restore voice");
                        helper.assertFalse(runtime.portalState(door).valid(), "An excluded portal must remain invalid");
                        ServerChunkEvents.FULL_CHUNK_STATUS_CHANGE.invoker().onFullChunkStatusChange(
                            level, chunk, FullChunkStatus.INACCESSIBLE, FullChunkStatus.FULL);
                        tick.run();
                        helper.assertTrue(runtime.portalState(door).valid(), "Promotion must restore portal state after observation");
                        helper.assertFalse(audible.getAsBoolean(), "Promotion must request new fields");
                        runFields.run();
                    }).thenWaitUntil(awaitAudible);
                }

                sequence.thenExecute(() -> {
                    extra.setPos(last.getX() + .5, last.getY(), last.getZ() + .5);
                    tick.run();
                    runFields.run();
                    preparation.join().release();
                    backend.deleteWorld(id);
                    helper.assertTrue(runtime.voiceSnapshot().audible().isEmpty(), "Attached level detachment must release its acoustic runtime");
                    ServerChunkEvents.CHUNK_LOAD.invoker().onChunkLoad(level, chunk, false);
                }).thenExecuteAfter(1, () -> {
                    helper.assertTrue(runtime.voiceSnapshot().audible().isEmpty(), "Late events and worker completions must leave detached routing retired");
                    registry.disconnect(speaker);
                    registry.disconnect(extra);
                    registry.disconnect(observer);
                    backend.shutdown();
                }).thenSucceed();
            });
    }

    @GameTest public void observerListenersAndAdministrativeSourcesUseExistingRoomsAndAttenuation(GameTestHelper helper) {
        var level = helper.getLevel();
        var source = helper.absolutePos(new BlockPos(1, 2, 1));
        var door = source.east();
        var target = source.east(2);
        var open = Blocks.OAK_DOOR.defaultBlockState().setValue(BlockStateProperties.OPEN, true)
            .setValue(net.minecraft.world.level.block.DoorBlock.FACING, net.minecraft.core.Direction.EAST);
        level.setBlock(door, open, 2);
        var grid = new AcousticGrid(source.getX(), target.getX(), source.getY(), source.getY(), source.getZ(), source.getZ());
        grid.set(grid.index(source), AcousticCellType.AIR);
        grid.set(grid.index(target), AcousticCellType.AIR);
        grid.set(grid.index(door), AcousticCellType.PORTAL);
        var descriptors = List.of(PortalDescriptor.capture(door, open));
        var topology = new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid, new PublishedAcousticGeometry(grid, descriptors)), List.of(), descriptors);
        var runtime = new AcousticRuntime(level, topology);
        var ghost = helper.makeMockServerPlayerInLevel();
        var observer = helper.makeMockServerPlayerInLevel();
        var admin = helper.makeMockServerPlayerInLevel();
        ghost.setInvisible(true);
        ghost.setPos(source.getX() + .5, source.getY(), source.getZ() + .5);
        observer.setPos(target.getX() + .5, target.getY(), target.getZ() + .5);
        admin.setPos(observer.position());
        try {
            runtime.tick(List.of(ghost), List.of(observer), List.of(admin), AcousticMode.DAY);
            var routing = net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(level.getServer()).snapshot();
            helper.assertTrue(runtime.voiceSnapshot().participants().contains(ghost.getUUID()) && !runtime.voiceSnapshot().participants().contains(observer.getUUID())
                && !runtime.voiceSnapshot().participants().contains(admin.getUUID()), "Observers must not be relabeled as participants");
            helper.assertTrue(net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(level.getServer()).snapshot().proximity(ghost, observer) == net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Decision.ALLOW, "Ghost voice reaches observer through open portal");
            helper.assertTrue(net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(level.getServer()).snapshot().proximity(admin, ghost) == net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Decision.ALLOW, "Admin speaks through the same spatial resolver");
            helper.assertTrue(net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(level.getServer()).snapshot().proximity(observer, admin) == net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Decision.ALLOW, "Ordinary observers speak to observers");
            helper.assertFalse(net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(level.getServer()).snapshot().proximity(observer, ghost) == net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Decision.ALLOW, "Observers cannot speak to participants");
            level.setBlock(door, open.setValue(BlockStateProperties.OPEN, false), 2);
            runtime.tick(List.of(ghost), List.of(observer), List.of(admin), AcousticMode.DAY);
            helper.assertTrue(net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(level.getServer()).snapshot().proximity(ghost, observer) == net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Decision.ALLOW, "Observer route crosses closed portal");
            observer.setPos(ghost.position());
            runtime.tick(List.of(ghost), List.of(observer), List.of(admin), AcousticMode.NIGHT);
            helper.assertTrue(net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(level.getServer()).snapshot().proximity(ghost, observer) == net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Decision.ALLOW, "Observer in ghost's night room hears ghost");
            helper.assertTrue(net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(level.getServer()).snapshot().proximity(admin, observer) == net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Decision.ALLOW, "Observer route crosses night rooms");
            helper.assertTrue(ghost.isInvisible(), "Acoustics cannot change ghost presentation");
            level.setBlock(door, Blocks.AIR.defaultBlockState(), 2);
            helper.assertFalse(net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(level.getServer()).snapshot().proximity(ghost, observer) == net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Decision.ALLOW, "Maintenance invalidates old permissions before world writes");
            observer.setPos(target.getX() + .5, target.getY(), target.getZ() + .5);
            runtime.tick(List.of(ghost), List.of(observer), List.of(admin), AcousticMode.DAY);
            helper.assertFalse(runtime.portalState(door).valid(), "A missing registered door must remain invalid for routing");
            helper.assertFalse(runtime.voiceSnapshot().canHear(ghost.getUUID(), observer.getUUID()),
                "An invalid portal must block day observer routes");
            runtime.tick(List.of(ghost), List.of(observer), List.of(admin), AcousticMode.NIGHT);
            helper.assertFalse(runtime.voiceSnapshot().canHear(ghost.getUUID(), observer.getUUID()),
                "An invalid portal must also block night observer routes");
            helper.assertTrue(runtime.topology().nightRooms() == topology.nightRooms(), "Published topology must stay unchanged");
        } finally {
            runtime.release();
            ghost.discard(); observer.discard(); admin.discard();
        }
        helper.succeed();
    }

    @GameTest public void asynchronousFieldsUseCurrentPositionsAndRejectOldPortalCompletions(GameTestHelper helper) {
        var level = helper.getLevel();
        var source = helper.absolutePos(new BlockPos(1, 2, 1));
        var door = source.east();
        var target = source.east(2);
        var moved = source.east(3);
        var topology = openDoorCorridor(level, source, door, moved);
        var open = level.getBlockState(door);
        var worker = new java.util.ArrayDeque<Runnable>();
        var runtime = new AcousticRuntime(level, topology, AcousticSearchMode.ASYNCHRONOUS_INDEXED, worker::add);
        var speaker = helper.makeMockServerPlayerInLevel();
        var listener = helper.makeMockServerPlayerInLevel();
        speaker.setPos(source.getX() + .5, source.getY(), source.getZ() + .5);
        listener.setPos(target.getX() + .5, target.getY(), target.getZ() + .5);
        var players = List.of(speaker, listener);
        runtime.tick(players, AcousticMode.DAY);
        helper.assertFalse(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Missing fields fail closed");
        while (!worker.isEmpty()) worker.removeFirst().run();
        speaker.setPos(moved.getX() + .5, moved.getY(), moved.getZ() + .5);
        Runnable placeCurrent = () -> {
            speaker.setPos(moved.getX() + .5, moved.getY(), moved.getZ() + .5);
            listener.setPos(target.getX() + .5, target.getY(), target.getZ() + .5);
        };
        helper.runAfterDelay(1, () -> {
            placeCurrent.run();
            runtime.tick(players, AcousticMode.DAY);
            helper.assertFalse(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Old source field cannot authorize moved speaker");
            while (!worker.isEmpty()) worker.removeFirst().run();
            // The completed moved-source field is still queued to the owner when the portal changes.
            runtime.blockChanging(door);
            level.setBlock(door, open.setValue(BlockStateProperties.OPEN, false), 2);
            runtime.tick(players, AcousticMode.DAY);
            helper.runAfterDelay(1, () -> {
                placeCurrent.run();
                runtime.tick(players, AcousticMode.DAY);
                helper.assertFalse(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Old portal completion cannot restore permissions");
                while (!worker.isEmpty()) worker.removeFirst().run();
                helper.succeedWhen(() -> {
                    placeCurrent.run();
                    runtime.tick(players, AcousticMode.DAY);
                    while (!worker.isEmpty()) worker.removeFirst().run();
                    runtime.tick(players, AcousticMode.DAY);
                    helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Current same-side listeners recover after valid fields complete: "
                        + runtime.cacheDiagnostics() + ", queued=" + worker.size() + ", revision=" + runtime.portalRevision()
                        + ", speaker=" + speaker.position() + ", listener=" + listener.position());
                    runtime.release();
                    while (!worker.isEmpty()) worker.removeFirst().run();
                    helper.assertTrue(runtime.workersFinished().isDone(), "Retirement must settle queued worker inputs");
                    helper.assertFalse(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Shutdown clears permissions");
                    VeiledVoiceRouting.clear(); speaker.discard(); listener.discard();
                });
            });
        });
    }
    @GameTest public void changingAudienceRevokesVoiceWhileMotionProjectionIsQueued(GameTestHelper helper) {
        var level = helper.getLevel();
        var door = helper.absolutePos(new BlockPos(2, 2, 1));
        var source = door.west();
        var target = door.east();
        var worker = new ArrayDeque<Runnable>();
        var runtime = new AcousticRuntime(level, openDoorCorridor(level, source, door, target),
            AcousticSearchMode.SYNCHRONOUS_INDEXED, worker::add);
        var registry = VoiceRoutingRegistry.forServer(level.getServer());
        var speaker = playerAt(helper, source);
        var listener = playerAt(helper, target);
        var participants = List.of(speaker, listener);
        try {
            runtime.tick(participants, AcousticMode.DAY);
            worker.removeFirst().run();
            runtime.tick(participants, AcousticMode.DAY);
            helper.assertTrue(registry.snapshot().proximity(speaker, listener) == SpatialVoiceSnapshot.Decision.ALLOW,
                "The current participant projection should allow speech through the open door");

            speaker.setPos(listener.position());
            runtime.tick(participants, AcousticMode.DAY);
            helper.assertTrue(!worker.isEmpty(), "Motion should queue a replacement projection");
            registry.attach(speaker, speaker.getUUID(), runtime.contextId(), SpatialVoiceSnapshot.Status.ACTIVE,
                SpatialVoiceSnapshot.Role.OBSERVER);
            helper.assertTrue(registry.snapshot().proximity(speaker, listener) == SpatialVoiceSnapshot.Decision.DENY,
                "The role change must revoke delivery before the projection worker completes");

            worker.removeFirst().run();
            runtime.tick(List.of(listener), List.of(speaker), List.of(), AcousticMode.DAY);
            worker.removeFirst().run();
            runtime.tick(List.of(listener), List.of(speaker), List.of(), AcousticMode.DAY);
            helper.assertTrue(registry.snapshot().proximity(speaker, listener) == SpatialVoiceSnapshot.Decision.DENY,
                "The former participant projection cannot restore the revoked audience");
            helper.assertTrue(registry.snapshot().proximity(listener, speaker) == SpatialVoiceSnapshot.Decision.ALLOW,
                "The replacement projection preserves the permitted direction");
        } finally {
            runtime.release();
            disconnectPlayers(registry, speaker, listener);
        }
        helper.succeed();
    }

    private static AcousticTopology openDoorCorridor(net.minecraft.server.level.ServerLevel level, BlockPos source, BlockPos door, BlockPos end) {
        var open = Blocks.OAK_DOOR.defaultBlockState().setValue(BlockStateProperties.OPEN, true)
            .setValue(net.minecraft.world.level.block.DoorBlock.FACING, net.minecraft.core.Direction.EAST);
        level.setBlockAndUpdate(door.below(), Blocks.STONE.defaultBlockState());
        level.setBlock(door, open, 2);

        var grid = new AcousticGrid(source.getX(), end.getX(), source.getY(), source.getY(), source.getZ(), source.getZ());
        for (int i = 0; i < grid.cellCount(); i++) grid.set(i, AcousticCellType.AIR);
        grid.set(grid.index(door), AcousticCellType.PORTAL);
        var descriptors = List.of(PortalDescriptor.capture(door, open));
        return new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid,
            new PublishedAcousticGeometry(grid, descriptors)), List.of(), descriptors);
    }

    @GameTest public void trapdoorRotationAndRedstoneChangeDaySoundButNotNightGeometry(GameTestHelper helper) {
        var level = helper.getLevel();
        var source = helper.absolutePos(new BlockPos(1, 2, 1));
        var door = source.east();
        var target = door.east();
        var published = Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(BlockStateProperties.OPEN, true)
            .setValue(net.minecraft.world.level.block.TrapDoorBlock.FACING, net.minecraft.core.Direction.WEST);
        level.setBlockAndUpdate(door, published);
        var grid = new AcousticGrid(source.getX(), target.getX(), source.getY(), source.getY(), source.getZ(), source.getZ());
        grid.set(grid.index(source), AcousticCellType.AIR);
        grid.set(grid.index(target), AcousticCellType.AIR);
        grid.set(grid.index(door), AcousticCellType.PORTAL);
        var descriptors = List.of(PortalDescriptor.capture(door, published));
        var topology = new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid,
            new PublishedAcousticGeometry(grid, descriptors)), List.of(), descriptors);
        var runtime = new AcousticRuntime(level, topology);
        var speaker = helper.makeMockServerPlayerInLevel();
        var listener = helper.makeMockServerPlayerInLevel();
        speaker.setPos(source.getX() + 0.5, source.getY(), source.getZ() + 0.5);
        listener.setPos(target.getX() + 0.5, target.getY(), target.getZ() + 0.5);
        try {
            runtime.tick(List.of(speaker, listener), AcousticMode.DAY);
            helper.assertFalse(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Upright plate must block eastward audio");
            long revision = runtime.portalRevision();
            level.setBlockAndUpdate(door, published.setValue(BlockStateProperties.OPEN, false));
            runtime.tick(List.of(speaker, listener), AcousticMode.DAY);
            helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Horizontal plate must allow lateral audio");
            helper.assertTrue(runtime.portalRevision() > revision && runtime.cost(speaker.getUUID(), listener.getUUID()) == 2,
                "Rotation must invalidate cached paths without adding an ordinary-door penalty");
            runtime.tick(List.of(speaker, listener), AcousticMode.NIGHT);
            helper.assertFalse(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Night must use published upright plate");
            var room = topology.nightRooms().roomAt(source);
            helper.assertFalse(runtime.movementStayedInNightRoom(Vec3.atCenterOf(door), Vec3.atCenterOf(target), room),
                "Current horizontal plate must not open published night boundary");
            speaker.setPos(door.getX() + 0.5, door.getY(), door.getZ() + 0.5);
            listener.setPos(source.getX() + 0.5, source.getY(), source.getZ() + 0.5);
            runtime.tick(List.of(speaker, listener), AcousticMode.NIGHT);
            helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Trapdoor volume must support night speech in its room");
            level.setBlockAndUpdate(door.north(), Blocks.REDSTONE_BLOCK.defaultBlockState());
            helper.assertTrue(level.getBlockState(door).getValue(BlockStateProperties.OPEN)
                && level.getBlockState(door).getValue(BlockStateProperties.POWERED), "Redstone must still open the trapdoor");
            helper.assertTrue(runtime.topology().nightRooms() == topology.nightRooms(), "Night rooms must remain immutable");
        } finally {
            VeiledVoiceRouting.clear(); speaker.discard(); listener.discard();
        }
        helper.succeed();
    }

    @GameTest public void solidPaneAndWallSamplesKeepOnePhysicallyIntersectedVoiceRoom(GameTestHelper helper) {
        var level = helper.getLevel();
        var air = helper.absolutePos(new BlockPos(1, 2, 1));
        var solid = air.east();
        var speaker = helper.makeMockServerPlayerInLevel();
        var listener = helper.makeMockServerPlayerInLevel();
        try {
            for (var block : List.of(Blocks.GLASS_PANE, Blocks.COBBLESTONE_WALL)) {
                var grid = new AcousticGrid(air.getX(), solid.getX(), air.getY(), air.getY() + 1, air.getZ(), air.getZ());
                var type = new AcousticClassifier().classify(block.defaultBlockState());
                helper.assertTrue(type == AcousticCellType.SOLID, "Pane and wall must remain acoustic solids");
                for (int y = 0; y <= 1; y++) {
                    grid.set(grid.index(air.above(y)), AcousticCellType.AIR);
                    grid.set(grid.index(solid.above(y)), type);
                    level.setBlockAndUpdate(solid.above(y), block.defaultBlockState());
                }
                var topology = new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid), List.of(), List.of());
                var runtime = new AcousticRuntime(level, topology);
                speaker.setPos(solid.getX() + 0.05, solid.getY(), solid.getZ() + 0.5);
                listener.setPos(air.getX() + 0.5, air.getY(), air.getZ() + 0.5);
                for (var mode : AcousticMode.values()) {
                    runtime.tick(List.of(speaker, listener), mode);
                    helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Intersected air room must retain speech in " + mode);
                    helper.assertTrue(runtime.voiceSnapshot().canHear(listener.getUUID(), speaker.getUUID()), "Listener must use that same single room");
                }
            }
        } finally {
            VeiledVoiceRouting.clear(); speaker.discard(); listener.discard();
        }
        helper.succeed();
    }

    @GameTest
    public void doorPollingRepublishesHearabilityWithoutRebuildingRooms(GameTestHelper helper) {
        var level = helper.getLevel();
        var source = helper.absolutePos(new BlockPos(1, 2, 1));
        var door = source.east();
        var target = door.east();
        level.setBlockAndUpdate(door.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(door, Blocks.OAK_DOOR.defaultBlockState().setValue(BlockStateProperties.OPEN, true)
            .setValue(net.minecraft.world.level.block.DoorBlock.FACING, net.minecraft.core.Direction.EAST));
        var grid = new AcousticGrid(source.getX(), target.getX(), source.getY(), source.getY(), source.getZ(), source.getZ());
        grid.set(grid.index(source), AcousticCellType.AIR);
        grid.set(grid.index(door), AcousticCellType.PORTAL);
        grid.set(grid.index(target), AcousticCellType.AIR);
        var descriptors = List.of(PortalDescriptor.capture(door, level.getBlockState(door)));
        var builder = new NightRoomIndexBuilder(grid, new PublishedAcousticGeometry(grid, descriptors));
        while (!builder.complete()) builder.step(2);
        var topology = new AcousticTopology(grid, builder.finish(), List.of(), descriptors);
        var runtime = new AcousticRuntime(level, topology);
        var speaker = helper.makeMockServerPlayerInLevel();
        var listener = helper.makeMockServerPlayerInLevel();
        speaker.setPos(source.getX() + 0.5, source.getY(), source.getZ() + 0.5);
        listener.setPos(target.getX() + 0.5, target.getY(), target.getZ() + 0.5);
        try {
            runtime.tick(List.of(speaker, listener), AcousticMode.DAY);
            helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Open portal must transmit voice");
            helper.assertFalse(runtime.voiceSnapshot().canHear(speaker.getUUID(), speaker.getUUID()), "Speakers must not hear themselves");
            helper.assertFalse(runtime.voiceSnapshot().canHear(listener.getUUID(), listener.getUUID()), "Listeners must not hear themselves");
            helper.assertTrue(runtime.trace(speaker.getUUID(), listener.getUUID()).cost() == runtime.cost(speaker.getUUID(), listener.getUUID()),
                "Trace must match the cached distance field");
            var initial = runtime.voiceSnapshot();
            var voiceServer = net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(level.getServer()).snapshot().serverId();
            var initialRouting = VeiledVoiceRouting.servers().get(voiceServer);
            var initialDiagnostics = runtime.cacheDiagnostics();
            runtime.tick(List.of(speaker, listener), AcousticMode.DAY);
            helper.assertTrue(initial == runtime.voiceSnapshot(), "Stationary audiences reuse the immutable voice snapshot");
            helper.assertTrue(initialRouting == VeiledVoiceRouting.servers().get(voiceServer), "Stationary audiences do not republish routing");
            helper.assertTrue(initialDiagnostics.equals(runtime.cacheDiagnostics()), "Reused routing does not look up source fields");
            var rooms = topology.nightRooms();
            long revision = runtime.portalRevision();
            runtime.tick(List.of(speaker, listener), AcousticMode.NIGHT);
            helper.assertFalse(net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(level.getServer()).snapshot().proximity(speaker, listener) == net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Decision.ALLOW, "Night must replace daytime voice routes");
            helper.assertFalse(runtime.trace(speaker.getUUID(), listener.getUUID()).reachable(), "Night trace must be blocked");
            helper.assertTrue(runtime.cost(speaker.getUUID(), listener.getUUID()) == AcousticConstants.IMPASSABLE, "Night cost must be blocked");
            helper.assertTrue(runtime.portalRevision() == revision, "Night closure must not change physical portals");
            listener.setPos(source.getX() + 0.5, source.getY(), source.getZ() + 0.5);
            runtime.tick(List.of(speaker, listener), AcousticMode.NIGHT);
            helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Same registered room must retain night speech");
            speaker.setPos(door.getX() + 0.5, door.getY(), door.getZ() + 0.5);
            runtime.tick(List.of(speaker, listener), AcousticMode.NIGHT);
            boolean doorwayBelongsToHouse = topology.nightRooms().roomAt(door)
                .equals(topology.nightRooms().roomAt(source));
            helper.assertTrue(doorwayBelongsToHouse == runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()),
                "Doorway speech follows the room on the closed panel's free side");
            helper.assertTrue(doorwayBelongsToHouse
                == (runtime.cost(speaker.getUUID(), listener.getUUID()) != AcousticConstants.IMPASSABLE),
                "Doorway diagnostics agree with published room ownership");
            speaker.setPos(source.getX() + 0.5, source.getY(), source.getZ() + 0.5);
            listener.setPos(target.getX() + 0.5, target.getY(), target.getZ() + 0.5);
            runtime.tick(List.of(speaker, listener), AcousticMode.DAY);
            helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Day must restore open portal routes");
            level.setBlockAndUpdate(door, level.getBlockState(door).setValue(BlockStateProperties.OPEN, false));
            runtime.tick(List.of(speaker, listener), AcousticMode.DAY);
            helper.assertTrue(runtime.portalRevision() > revision, "Closed portal must invalidate source fields");
            helper.assertFalse(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Closed portal must block voice");
            helper.assertFalse(runtime.trace(speaker.getUUID(), listener.getUUID()).reachable(), "Closed portal must block the trace");
            helper.assertTrue(initial.canHear(speaker.getUUID(), listener.getUUID()), "Published snapshots must remain immutable");
            level.setBlockAndUpdate(door, level.getBlockState(door).setValue(BlockStateProperties.OPEN, true));
            runtime.tick(List.of(speaker, listener), AcousticMode.DAY);
            helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()), "Reopened portal must restore voice");
            helper.assertTrue(runtime.topology() == topology && topology.nightRooms() == rooms, "Portal changes must not rebuild topology");
            helper.assertTrue(!runtime.locateNightRoom(speaker).equals(runtime.locateNightRoom(listener)), "Open portal must not merge night rooms");
        } finally {
            VeiledVoiceRouting.clear();
            speaker.discard();
            listener.discard();
        }
        helper.succeed();
    }
}
