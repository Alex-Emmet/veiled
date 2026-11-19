package net.methanium.veiled.server;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.server.item.inventory.*;

import net.methanium.veiled.server.runtime.*;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.server.audience.ObserverMode;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.GameType;

public final class ObserverAdmissionGameTests {
    @GameTest public void referenceInventoryGuardsAndReconciliation(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var manager = ServerRuntime.get(server);
        var observer = ObserverTestMatch.player(manager, "RefObserver");
        var participant = ObserverTestMatch.player(manager, "ReferencePlayer");
        var pos = helper.absolutePos(new net.minecraft.core.BlockPos(1, 2, 1));
        var spawn = new PositionRegion(pos.getX() + .5, pos.getY(), pos.getZ() + .5, 0, 0, 1);
        try (var match = new ObserverTestMatch(manager, helper.getLevel(), spawn, List.of(participant.getUUID()))) {
            manager.observerLifecycle().observe(observer, ObserverMode.NORMAL);
            var toolkit = manager.observerLifecycle().toolkit();
            var binding = toolkit.binding(observer.getUUID());
            var inventory = observer.getInventory();
            var original = inventory.getItem(binding.slot()).copy();
            helper.assertTrue(manager.observerReferences().validInventory(observer, manager.roomEpoch(), binding.matchId(), binding.observerSessionId()),
                "Current association and tool authorize the menu");
            helper.assertFalse(manager.observerReferences().validInventory(observer, manager.roomEpoch(), binding.matchId(), java.util.UUID.randomUUID()),
                "A stale association cannot authorize the menu");
            var forged = original.copy();
            forged.set(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE, java.util.UUID.randomUUID().toString());
            inventory.setItem(binding.slot(), forged);
            helper.assertFalse(manager.observerReferences().validInventory(observer, manager.roomEpoch(), binding.matchId(), binding.observerSessionId()),
                "A forged reference identity cannot authorize the menu");
            inventory.setItem(binding.slot(), original.copy());
            int other = binding.slot() == 0 ? 1 : 0;
            int unrelated = binding.slot() == 2 ? 3 : 2;
            inventory.setItem(other, original.copy());
            inventory.setItem(unrelated, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND));
            observer.containerMenu.setCarried(original.copy());
            toolkit.markDirty(observer.getUUID());
            toolkit.reconcileBoundSlots(observer);
            helper.assertTrue(inventory.getItem(other).isEmpty() && observer.containerMenu.getCarried().isEmpty(),
                "Reconciliation removes copies of the bound reference");
            helper.assertTrue(inventory.getItem(unrelated).is(net.minecraft.world.item.Items.DIAMOND),
                "Reconciliation leaves unrelated items untouched");
            helper.assertTrue(net.minecraft.world.item.ItemStack.isSameItemSameComponents(original, inventory.getItem(binding.slot())),
                "Reconciliation retains the authoritative reference");

            var chest = net.minecraft.world.inventory.ChestMenu.threeRows(42, inventory);
            observer.containerMenu = chest;
            int referenceMenuSlot = chest.findSlot(inventory, binding.slot()).orElseThrow();
            var click = new net.minecraft.network.protocol.game.ServerboundContainerClickPacket(42, 0,
                (short) referenceMenuSlot, (byte) 0, net.minecraft.world.inventory.ContainerInput.PICKUP,
                new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>(), net.minecraft.network.HashedStack.EMPTY);
            helper.assertTrue(net.methanium.veiled.server.item.inventory.ObserverReferenceMutationPolicy.containerClick(observer, binding, click),
                "Chest menu resolves the actual backing reference slot");
            var swap = new net.minecraft.network.protocol.game.ServerboundContainerClickPacket(42, 0,
                (short) 0, (byte) binding.slot(), net.minecraft.world.inventory.ContainerInput.SWAP,
                new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>(), net.minecraft.network.HashedStack.EMPTY);
            helper.assertTrue(net.methanium.veiled.server.item.inventory.ObserverReferenceMutationPolicy.containerClick(observer, binding, swap),
                "Number-key swaps protect the reserved hotbar slot");
            var drag = new net.minecraft.network.protocol.game.ServerboundContainerClickPacket(42, 0,
                (short) referenceMenuSlot, (byte) 1, net.minecraft.world.inventory.ContainerInput.QUICK_CRAFT,
                new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>(), net.minecraft.network.HashedStack.EMPTY);
            helper.assertTrue(net.methanium.veiled.server.item.inventory.ObserverReferenceMutationPolicy.containerClick(observer, binding, drag),
                "Quick craft cannot target the reserved slot");
            chest.setCarried(original.copy());
            var collect = new net.minecraft.network.protocol.game.ServerboundContainerClickPacket(42, 0,
                (short) 0, (byte) 0, net.minecraft.world.inventory.ContainerInput.PICKUP_ALL,
                new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>(), net.minecraft.network.HashedStack.EMPTY);
            helper.assertTrue(net.methanium.veiled.server.item.inventory.ObserverReferenceMutationPolicy.containerClick(observer, binding, collect),
                "A reference on the cursor cannot be collected or moved");
            chest.setCarried(net.minecraft.world.item.ItemStack.EMPTY);
            inventory.setItem(net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND, original.copy());
            var offhandSwap = new net.minecraft.network.protocol.game.ServerboundContainerClickPacket(42, 0,
                (short) 0, (byte) 40, net.minecraft.world.inventory.ContainerInput.SWAP,
                new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>(), net.minecraft.network.HashedStack.EMPTY);
            helper.assertTrue(net.methanium.veiled.server.item.inventory.ObserverReferenceMutationPolicy.containerClick(observer, binding, offhandSwap),
                "Offhand swaps cannot move a reference copy");
            inventory.setItem(net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND, net.minecraft.world.item.ItemStack.EMPTY);
            inventory.setSelectedSlot(binding.slot());
            observer.connection.handlePlayerAction(new net.minecraft.network.protocol.game.ServerboundPlayerActionPacket(
                net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND,
                net.minecraft.core.BlockPos.ZERO, net.minecraft.core.Direction.DOWN));
            helper.assertTrue(inventory.getItem(binding.slot()).is(net.methanium.veiled.item.VeiledItems.GRIMOIRE)
                && inventory.getItem(net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND).isEmpty(),
                "The offhand action packet cannot move the selected reference");
            var ordinary = new net.minecraft.network.protocol.game.ServerboundContainerClickPacket(42, 0,
                (short) 0, (byte) 0, net.minecraft.world.inventory.ContainerInput.PICKUP,
                new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>(), net.minecraft.network.HashedStack.EMPTY);
            helper.assertFalse(net.methanium.veiled.server.item.inventory.ObserverReferenceMutationPolicy.containerClick(observer, binding, ordinary),
                "Unrelated chest slots remain usable");
            observer.containerMenu = observer.inventoryMenu;
            helper.assertTrue(observer.drop(original.copy(), false, net.minecraft.util.Prediction.SERVER_ONLY) == null,
                "Ordinary observers cannot drop the reference");
            inventory.setItem(binding.slot(), new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.EMERALD));
            inventory.setItem(other, original.copy());
            toolkit.retire(observer.getUUID());
            helper.assertTrue(match.session.items().require(binding.itemId()).location() instanceof net.methanium.veiled.game.items.item.model.ItemLocation.Consumed,
                "Retirement consumes the reference record");
            helper.assertTrue(inventory.getItem(other).isEmpty() && inventory.getItem(binding.slot()).is(net.minecraft.world.item.Items.EMERALD),
                "Retirement clears matching copies and preserves a replacement item");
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
            var firstBinding = manager.observerLifecycle().toolkit().binding(observer.getUUID());
            manager.observerLifecycle().observe(observer, ObserverMode.NORMAL);
            helper.assertTrue(firstBinding.equals(manager.observerLifecycle().toolkit().binding(observer.getUUID())),
                "Repeating the same admission preserves the association and item IDs");
            helper.assertTrue(match.session.findPlayer(observer.getUUID()) == null, "Observer must remain outside the rules roster");
            helper.assertTrue(manager.waitingRoster.entries().equals(roster), "Observer admission must not edit the waiting roster");
            helper.assertTrue(observer.isInvisible() && observer.gameMode.getGameModeForPlayer() == GameType.ADVENTURE,
                "Normal observation uses invisible Adventure mode");
            helper.assertFalse(manager.voice().effectivelyMuted(observer.getUUID()), "Ordinary observers are not muted by membership");
            manager.voice().setMuted(observer.getUUID(), true);
            server.getPlayerList().op(identity, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), java.util.Optional.empty());
            var before = observer.position();
            manager.observerLifecycle().observe(observer, ObserverMode.ADMIN);
            var promotedBinding = manager.observerLifecycle().toolkit().binding(observer.getUUID());
            helper.assertTrue(!firstBinding.observerSessionId().equals(promotedBinding.observerSessionId())
                && !firstBinding.itemId().equals(promotedBinding.itemId()), "Changing modes issues a new association and reference");
            helper.assertTrue(match.session.items().require(firstBinding.itemId()).location() instanceof net.methanium.veiled.game.items.item.model.ItemLocation.Consumed,
                "Changing modes consumes the old reference");
            int reservedMenuSlot = observer.inventoryMenu.findSlot(observer.getInventory(), promotedBinding.slot()).orElseThrow();
            observer.connection.handleSetCreativeModeSlot(new net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket(
                reservedMenuSlot, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND)));
            helper.assertTrue(observer.getInventory().getItem(promotedBinding.slot()).is(net.methanium.veiled.item.VeiledItems.GRIMOIRE),
                "Creative packets cannot replace the reserved reference");
            int freeInventorySlot = promotedBinding.slot() == 1 ? 2 : 1;
            int freeMenuSlot = observer.inventoryMenu.findSlot(observer.getInventory(), freeInventorySlot).orElseThrow();
            observer.connection.handleSetCreativeModeSlot(new net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket(
                freeMenuSlot, observer.getInventory().getItem(promotedBinding.slot()).copy()));
            helper.assertTrue(observer.getInventory().getItem(freeInventorySlot).isEmpty(),
                "Creative packets cannot insert a reference copy");
            var forgedDefinition = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE);
            forgedDefinition.set(net.methanium.veiled.item.VeiledItems.ITEM_DEFINITION, "veiled:grimoire");
            observer.connection.handleSetCreativeModeSlot(new net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket(
                freeMenuSlot, forgedDefinition));
            helper.assertTrue(observer.getInventory().getItem(freeInventorySlot).isEmpty(),
                "Creative packets cannot insert a forged reference definition");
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
