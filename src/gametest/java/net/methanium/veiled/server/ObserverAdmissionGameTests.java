package net.methanium.veiled.server;

import net.methanium.veiled.server.item.inventory.*;

import net.methanium.veiled.server.runtime.*;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.audience.ObserverMode;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.GameType;

public final class ObserverAdmissionGameTests {
    @GameTest public void observerInventoryUsesCurrentAssociation(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var manager = ServerRuntime.get(server);
        var observer = ObserverTestMatch.player(manager, "RefObserver");
        var participant = ObserverTestMatch.player(manager, "ReferencePlayer");
        var pos = helper.absolutePos(new net.minecraft.core.BlockPos(1, 2, 1));
        var spawn = new PositionRegion(pos.getX() + .5, pos.getY(), pos.getZ() + .5, 0, 0, 1);
        try (var match = new ObserverTestMatch(manager, helper.getLevel(), spawn, List.of(participant.getUUID()))) {
            manager.observerLifecycle().observe(observer, ObserverMode.NORMAL);
            var frame = manager.observerInteractions().capture(observer);
            var data = new ObserverInventoryMenu.OpeningData(manager.roomEpoch(), match.session.matchId().value(),
                frame.entry().observerSessionId(), java.util.UUID.randomUUID());
            helper.assertTrue(data.matches(frame), "Current association authorizes the menu");
            var stale = new ObserverInventoryMenu.OpeningData(data.roomEpoch(), data.matchId(),
                java.util.UUID.randomUUID(), data.requestId());
            helper.assertFalse(stale.matches(frame), "A stale association cannot authorize the menu");
            helper.assertTrue(observer.getInventory().isEmpty(), "Observing leaves the inventory empty");
        } finally {
            server.getPlayerList().remove(observer);
            server.getPlayerList().remove(participant);
        }
        helper.succeed();
    }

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
            reject(() -> manager.observerLifecycle().observe(participant, ObserverMode.NORMAL));
            reject(() -> manager.observerLifecycle().observe(observer, ObserverMode.ADMIN));
            manager.observerLifecycle().observe(observer, ObserverMode.NORMAL);
            var ordinary = manager.observers().find(observer.getUUID()).orElseThrow();
            manager.observerLifecycle().observe(observer, ObserverMode.NORMAL);
            helper.assertTrue(ordinary.equals(manager.observers().find(observer.getUUID()).orElseThrow()),
                "Repeating the same admission preserves the association");
            helper.assertTrue(match.session.findPlayer(observer.getUUID()) == null, "Observer must remain outside the rules roster");
            helper.assertTrue(manager.waitingRoster.entries().equals(roster), "Observer admission must not edit the waiting roster");
            helper.assertTrue(observer.isInvisible() && observer.gameMode.getGameModeForPlayer() == GameType.ADVENTURE,
                "Normal observation uses invisible Adventure mode");
            helper.assertFalse(manager.voice().effectivelyMuted(observer.getUUID()), "Ordinary observers are not muted by membership");
            manager.voice().setMuted(observer.getUUID(), true);
            server.getPlayerList().op(identity, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), java.util.Optional.empty());
            var before = observer.position();
            manager.observerLifecycle().observe(observer, ObserverMode.ADMIN);
            var promoted = manager.observers().find(observer.getUUID()).orElseThrow();
            helper.assertTrue(!ordinary.observerSessionId().equals(promoted.observerSessionId()),
                "Changing modes issues a new association");
            int freeInventorySlot = 1;
            int freeMenuSlot = observer.inventoryMenu.findSlot(observer.getInventory(), freeInventorySlot).orElseThrow();
            observer.connection.handleSetCreativeModeSlot(new net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket(
                freeMenuSlot, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND)));
            helper.assertTrue(observer.getInventory().getItem(freeInventorySlot).is(net.minecraft.world.item.Items.DIAMOND),
                "Unrelated Creative edits remain available");
            helper.assertTrue(observer.position().equals(before) && !observer.isInvisible() && observer.isCreative(), "Promotion must preserve position and enable visible Creative mode");
            helper.assertTrue(manager.voice().effectivelyMuted(observer.getUUID()), "Promotion must preserve independent moderator mutes");
            manager.voice().setMuted(observer.getUUID(), false);
            helper.assertFalse(manager.voice().effectivelyMuted(observer.getUUID()), "Unmuted administrators may speak");
            helper.assertTrue(manager.worldAccess().canModifyWorld(observer), "Authorized admin observer may edit the disposable world");
            var block = position.east();
            helper.getLevel().setBlock(block, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 2);
            helper.assertTrue(observer.gameMode.destroyBlock(block), "Authorized admin can break runtime blocks through the real server operation");
            helper.assertTrue(match.session.auditEntries().stream().anyMatch(entry -> entry.type().equals("observer_world_change")),
                "Administrative interventions must be audited");
            server.getPlayerList().deop(identity);
            helper.assertFalse(manager.worldAccess().canModifyWorld(observer), "World edits must fail immediately after permission revocation");
            manager.observerCoordinator.tick();
            helper.assertTrue(manager.observers().ordinaryObserver(observer.getUUID()) && !observer.isCreative(), "Tick must demote revoked administrators");
            manager.observerLifecycle().leave(observer);
            helper.assertFalse(manager.observers().observing(observer.getUUID()), "Departure removes membership");
            helper.assertTrue(observer.level().dimension().equals(manager.lobbyAccess().lobbyDimension()) && !observer.isInvisible(), "Departure restores lobby state");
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
