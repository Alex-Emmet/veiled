package net.methanium.veiled.server;

import net.methanium.veiled.game.session.error.GameRuleException;

import net.methanium.veiled.server.match.*;
import net.methanium.veiled.server.runtime.*;

import java.util.EnumMap;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.gametest.framework.GameTestHelper;

public final class MatchTerminationGameTests {
    @GameTest(maxTicks = 50000)
    public void manualStopRetriesEveryStageWithoutRepeatingCompletedStages(GameTestHelper helper) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        String id = "termination_" + UUID.randomUUID().toString().replace("-", "");
        manager.worldHost.createNewEditorWorldAsync(id, UUID.randomUUID(), 8).whenComplete((runtime, failure) ->
            helper.runAfterDelay(1, () -> {
                if (failure != null) { helper.fail(failure.toString()); return; }
                var match = new ObserverTestMatch(manager, runtime.level(), new PositionRegion(.5, 80, .5, 0, 0, 1),
                    List.of(UUID.randomUUID()), runtime);
                var attempts = new EnumMap<MatchShutdownStage, Integer>(MatchShutdownStage.class);
                manager.shutdown.faultInjector = stage -> {
                    if (attempts.merge(stage, 1, Integer::sum) == 1) throw new IllegalStateException("Injected " + stage);
                };
                try {
                    helper.assertTrue(manager.shutdownCoordinator().stopGame(), "Manual stop must accept termination despite a cleanup failure");
                    helper.assertTrue(manager.session() == match.session, "A failed stage must retain runtime ownership");
                    helper.assertTrue(manager.shutdown.terminationRequested(match.session), "Termination intent must survive failure");
                    helper.assertFalse(manager.matchMutationsAllowed(match.session), "Gameplay must stop immediately");
                    try {
                        manager.requireSession();
                        throw new AssertionError("Terminating match accepted a mutation");
                    } catch (GameRuleException expected) { }
                    for (int retry = 0; retry < 20 && manager.session() != null; retry++) {
                        helper.assertFalse(manager.matchMutationsAllowed(match.session), "Retries must not resume gameplay");
                        manager.shutdown.tickTermination(manager.shutdown.finishRetryNotBeforeTick);
                    }
                    verifyTermination(helper, manager, match, attempts);
                } catch (Throwable error) {
                    manager.shutdown.faultInjector = stage -> {};
                    manager.shutdown.finishRetryNotBeforeTick = 0;
                    manager.shutdown.tickTermination(manager.server.getTickCount());
                    helper.fail(error.toString());
                }
            }));
    }

    private static void verifyTermination(GameTestHelper helper, GameManager manager, ObserverTestMatch match,
            EnumMap<MatchShutdownStage, Integer> attempts) {
        helper.assertTrue(manager.session() == null, "Retry ticks must complete termination without another stop command");
        manager.shutdown.faultInjector = stage -> {};
        for (var stage : MatchShutdownStage.values()) {
            if (stage == MatchShutdownStage.COMPLETE) continue;
            int expected = stage == MatchShutdownStage.WORLD_RELEASE ? 6 : 2;
            helper.assertTrue(attempts.getOrDefault(stage, 0) == expected, "Unexpected stage attempts: " + stage + " " + attempts);
        }
        helper.assertTrue(manager.server.getLevel(match.world.level().dimension()) == null, "Runtime must be detached");
        helper.assertTrue(manager.shutdownCoordinator().terminationStatus().isEmpty(), "Completed termination must relinquish its state");
        helper.assertTrue(match.session.matchId().value().equals(manager.lifecycle().matchId()),
            "Waiting publication must identify the released match even before its first lifecycle broadcast");
        helper.succeed();
    }
}
