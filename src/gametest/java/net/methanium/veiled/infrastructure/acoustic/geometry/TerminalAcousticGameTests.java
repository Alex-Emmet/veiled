package net.methanium.veiled.infrastructure.acoustic.geometry;

import java.util.ArrayDeque;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.config.model.MatchEndAudioSettings;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticSearchMode;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot;
import net.methanium.veiled.server.spatial.VoiceRoutingRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;

public final class TerminalAcousticGameTests {
    @GameTest
    public void requiredBranchesFollowProgressAndListenerProfile(GameTestHelper helper) {
        var level = helper.getLevel();
        var start = helper.absolutePos(new BlockPos(1, 2, 1));
        var grid = new AcousticGrid(start.getX(), start.getX() + 4, start.getY(), start.getY(), start.getZ(), start.getZ());
        for (int index = 0; index < grid.cellCount(); index++) grid.set(index, AcousticCellType.AIR);
        var topology = new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid), List.of(), List.of());
        var worker = new ArrayDeque<Runnable>();
        var runtime = new AcousticRuntime(level, topology, AcousticSearchMode.ASYNCHRONOUS_INDEXED, worker::add);
        var registry = VoiceRoutingRegistry.forServer(level.getServer());
        var speaker = helper.makeMockServerPlayerInLevel();
        var listener = helper.makeMockServerPlayerInLevel();
        var observer = helper.makeMockServerPlayerInLevel();
        speaker.setPos(start.getX() + .5, start.getY(), start.getZ() + .5);
        listener.setPos(start.getX() + 1.5, start.getY(), start.getZ() + .5);
        observer.setPos(start.getX() + 2.5, start.getY(), start.getZ() + .5);
        var participants = List.of(speaker, listener);
        var settings = MatchEndAudioSettings.defaults();

        Runnable tickParticipants = () -> runtime.tick(participants, AcousticMode.NIGHT);
        Runnable tickWithObserver = () -> runtime.tick(participants, List.of(observer), List.of(), AcousticMode.NIGHT);
        try {
            tickParticipants.run();
            advance(worker, tickParticipants);
            advance(worker, tickParticipants);
            helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()),
                "Night source routes must be ready before the transition");

            runtime.terminal(0, settings);
            tickParticipants.run();
            helper.assertTrue(!worker.isEmpty(), "The target fields should prefetch at zero progress");
            advance(worker, tickParticipants);
            helper.assertTrue(runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()),
                "An unfinished target field must leave the ready source audible at zero progress");

            runtime.terminal(.5, settings);
            tickWithObserver.run();
            advance(worker, tickWithObserver);
            helper.assertTrue(runtime.voiceSnapshot().pending(speaker.getUUID(), AcousticListeningProfile.OBSERVER),
                "New observer work must be pending for the observer profile");
            helper.assertFalse(runtime.voiceSnapshot().pending(speaker.getUUID(), AcousticListeningProfile.PARTICIPANT),
                "Pending observer work must leave current participant fields ready");
            helper.assertTrue(registry.snapshot().proximity(speaker, listener) == SpatialVoiceSnapshot.Decision.ALLOW,
                "The participant route must stay audible while observer fields are pending");
            helper.assertTrue(registry.snapshot().proximity(speaker, observer) == SpatialVoiceSnapshot.Decision.DENY,
                "The observer must wait for both required branches while the mix is in progress");
            runtime.terminal(1, settings);
            advance(worker, tickWithObserver);
            advance(worker, tickWithObserver);
            helper.assertTrue(registry.snapshot().proximity(speaker, observer) == SpatialVoiceSnapshot.Decision.ALLOW,
                "Completed target fields must restore observer routing after source retirement");
            helper.assertTrue(runtime.voiceSnapshot().mixes().get(speaker.getUUID()).get(observer.getUUID()).sourceGain() == 0,
                "The final mix must use the target branch alone");
        } finally {
            runtime.release();
            AcousticRuntimeGameTests.disconnectPlayers(registry, speaker, listener, observer);
        }
        helper.succeed();
    }

    private static void advance(ArrayDeque<Runnable> worker, Runnable tick) {
        while (!worker.isEmpty()) worker.removeFirst().run();
        tick.run();
    }
}
