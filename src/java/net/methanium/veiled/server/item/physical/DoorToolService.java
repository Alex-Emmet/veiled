package net.methanium.veiled.server.item.physical;

import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.server.item.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.items.item.transaction.ItemRequestIds;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;

public final class DoorToolService {
    private DoorToolService() {}

    public static InteractionResult use(ServerPlayer player, net.minecraft.server.level.ServerLevel level,
            net.minecraft.world.InteractionHand hand, net.minecraft.world.phys.BlockHitResult hit,
            GameSession session, net.methanium.veiled.infrastructure.acoustic.access.MatchPortalStateController portalStates,
            net.methanium.veiled.infrastructure.acoustic.access.MatchPortalAccessService portalAccess,
            net.minecraft.server.level.ServerLevel matchLevel) {
        var stack = player.getItemInHand(hand);
        ItemKind kind = net.methanium.veiled.item.VeiledItems.kind(stack.getItem());
        if (kind != ItemKind.CROWBAR && kind != ItemKind.LOCKPICK) return InteractionResult.PASS;
        var manager = net.methanium.veiled.server.ServerRuntime.get(level.getServer());
        if (manager.matchPortals().destinationPending(player)) return InteractionResult.FAIL;
        if (!MatchPhysicalAccess.mutation(manager, session, player)
                || matchLevel != level || player.level() != level
                || portalStates == null || portalAccess == null) return InteractionResult.PASS;
        if (session.phase() != MatchPhase.FREE_DAY) return InteractionResult.FAIL;

        int slot = hand == net.minecraft.world.InteractionHand.MAIN_HAND
            ? player.getInventory().getSelectedSlot() : net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND;
        MatchItem item = new ItemStackAdapter().validate(stack, session.matchId().value(), session.items());
        if (item == null || !item.location().equals(new ItemLocation.Held(player.getUUID(), slot))
                || item.kind() != kind || item.remainingUses() < 1 || player.isSpectator()
                || !player.isWithinBlockInteractionRange(hit.getBlockPos(), 0.0)) return InteractionResult.FAIL;

        if (portalStates.isWedged(hit.getBlockPos())) return InteractionResult.FAIL;

        boolean consumed = false;
        try {
            if (kind == ItemKind.CROWBAR && portalStates.isBreached(hit.getBlockPos())) return InteractionResult.SUCCESS;
            if (!consumeUse(session, player, item)) return InteractionResult.FAIL;
            consumed = true;
            boolean applied = kind == ItemKind.CROWBAR
                ? portalStates.breach(hit.getBlockPos()) || portalStates.isBreached(hit.getBlockPos())
                : portalStates.openOnceWithBypass(player, hit.getBlockPos(), portalAccess);
            if (!applied) {
                restoreUse(session, player, item);
                consumed = false;
                return InteractionResult.FAIL;
            }
            return InteractionResult.SUCCESS;
        } catch (IllegalArgumentException invalidTarget) {
            if (consumed) restoreUse(session, player, item);
            return InteractionResult.FAIL;
        }
    }

    private static boolean consumeUse(GameSession session, ServerPlayer player, MatchItem item) {
        var result = session.itemOperations().useLimitedTool(player.getUUID(), ItemRequestIds.create(), item.id(), item.revision(),
            session.currentTick());
        if (result.status() != net.methanium.veiled.game.items.item.model.ItemOperationResult.Status.SUCCEEDED) return false;
        session.host().reconcileMatchInventory(session, player.getUUID());
        return true;
    }

    private static void restoreUse(GameSession session, ServerPlayer player, MatchItem before) {
        MatchItem current = session.items().require(before.id());
        session.items().apply(java.util.List.of(
            new net.methanium.veiled.game.items.item.model.ItemMutation.SetUses(before.id(), before.remainingUses()),
            new net.methanium.veiled.game.items.item.model.ItemMutation.Move(before.id(), before.location(), current.revision())),
            session.currentTick());
        session.host().reconcileMatchInventory(session, player.getUUID());
    }
}
