package net.methanium.veiled.server;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.server.audience.ObserverMode;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.GameType;

public final class ObserverAdmissionGameTests {
    @GameTest public void admissionModesPermissionRevocationAndRosterIsolation(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var manager = ServerRuntime.get(server);
        var participant = ObserverTestMatch.player(manager, "Participant");
        var observer = ObserverTestMatch.player(manager, "Observer");
        var identity = new net.minecraft.server.players.NameAndId(observer.getGameProfile());
        var position = helper.absolutePos(new net.minecraft.core.BlockPos(1, 2, 1));
        var spawn = new PositionRegion(position.getX() + .5, position.getY(), position.getZ() + .5, 0, 0, 1);
        var roster = manager.waitingRoster.entries();
        try (var match = new ObserverTestMatch(manager, helper.getLevel(), spawn, List.of(participant.getUUID()))) {
            reject(() -> manager.observe(participant, ObserverMode.NORMAL));
            reject(() -> manager.observe(observer, ObserverMode.ADMIN));
            manager.observe(observer, ObserverMode.NORMAL);
            helper.assertTrue(match.session.findPlayer(observer.getUUID()) == null, "Observer must remain outside the rules roster");
            helper.assertTrue(manager.waitingRoster.entries().equals(roster), "Observer admission must not edit the waiting roster");
            helper.assertTrue(observer.isInvisible() && observer.gameMode.getGameModeForPlayer() == GameType.ADVENTURE,
                "Normal observation uses invisible Adventure mode");
            helper.assertTrue(manager.voice().effectivelyMuted(observer.getUUID()), "Ordinary microphones must be blocked");
            manager.voice().setMuted(observer.getUUID(), true);
            server.getPlayerList().op(identity, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), java.util.Optional.empty());
            var before = observer.position();
            manager.observe(observer, ObserverMode.ADMIN);
            helper.assertTrue(observer.position().equals(before) && !observer.isInvisible() && observer.isCreative(), "Promotion must preserve position and enable visible Creative mode");
            helper.assertTrue(manager.voice().effectivelyMuted(observer.getUUID()), "Promotion must preserve independent moderator mutes");
            manager.voice().setMuted(observer.getUUID(), false);
            helper.assertFalse(manager.voice().effectivelyMuted(observer.getUUID()), "Unmuted administrators may speak");
            helper.assertTrue(manager.canModifyWorld(observer), "Authorized admin observer may edit the disposable world");
            var block = position.east();
            helper.getLevel().setBlock(block, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 2);
            helper.assertTrue(observer.gameMode.destroyBlock(block), "Authorized admin can break runtime blocks through the real server operation");
            helper.assertTrue(match.session.auditEntries().stream().anyMatch(entry -> entry.type().equals("observer_world_change")),
                "Administrative interventions must be audited");
            server.getPlayerList().deop(identity);
            helper.assertFalse(manager.canModifyWorld(observer), "World edits must fail immediately after permission revocation");
            manager.observerCoordinator.tick();
            helper.assertTrue(manager.observers().ordinaryObserver(observer.getUUID()) && !observer.isCreative(), "Tick must demote revoked administrators");
            manager.leaveObservation(observer);
            helper.assertFalse(manager.observers().observing(observer.getUUID()), "Departure removes membership");
            helper.assertTrue(observer.level().dimension().equals(manager.lobbyDimension()) && !observer.isInvisible(), "Departure restores lobby state");
            helper.assertTrue(manager.waitingRoster.entries().equals(roster), "Departure must not edit the waiting roster");
        } finally {
            server.getPlayerList().deop(identity);
            manager.voice().setMuted(observer.getUUID(), false);
            server.getPlayerList().remove(observer);
            server.getPlayerList().remove(participant);
        }
        helper.succeed();
    }

    private static void reject(Runnable operation) {
        try { operation.run(); } catch (VeiledOperationException expected) { return; }
        throw new AssertionError("Observer admission unexpectedly succeeded");
    }
}
