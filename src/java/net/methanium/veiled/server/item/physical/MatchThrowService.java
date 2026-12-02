package net.methanium.veiled.server.item.physical;

import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.server.item.*;

import net.methanium.veiled.game.session.state.*;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.item.ItemThrowTuning;
import net.methanium.veiled.network.payload.inventory.BeginItemThrowPayload;
import net.methanium.veiled.network.payload.inventory.FinishItemThrowPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

public final class MatchThrowService {
    private static final long MAX_PENDING_TICKS = 20 * 60;

    private record PendingThrow(UUID matchId, long token, int slot, ItemStack snapshot, long startedTick,
            UUID finishOperation, boolean entireStack, long finishTick) {}

    private final Map<UUID, PendingThrow> pending = new HashMap<>();
    private final Map<UUID, Long> cancelled = new HashMap<>();
    private final ItemStackAdapter stacks = new ItemStackAdapter();
    private final GroundItemInteractionService interactions = new GroundItemInteractionService();

    public boolean begin(ServerPlayer player, BeginItemThrowPayload payload) {
        PendingThrow existing = pending.get(player.getUUID());
        // An identical retry keeps the original start; a changed slot or stack cannot reuse the token.
        if (existing != null && existing.token() == payload.token() && existing.matchId().equals(payload.matchId())) {
            return existing.slot() == payload.selectedSlot() && net.methanium.veiled.item.ItemThrowState.sameStack(
                existing.snapshot(), player.getInventory().getItem(existing.slot()));
        }
        if (Objects.equals(cancelled.get(player.getUUID()), payload.token())) return false;

        pending.remove(player.getUUID());
        GameSession session = admittedSession(player, payload.matchId());
        if (session == null) return false;
        int slot = player.getInventory().getSelectedSlot();
        if (slot != payload.selectedSlot() || slot < 0 || slot >= 9) return false;
        ItemStack current = player.getInventory().getItem(slot);
        if (current.isEmpty()) return false;
        var identity = stacks.inspectCurrent(current, session.matchId().value(), session.items());
        if (identity.identity() == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM) return false;
        var item = identity.item();
        if (item != null && (!item.location().equals(new ItemLocation.Held(player.getUUID(), slot))
                || !session.items().controls(player.getUUID(), item.id())
                || !session.itemSystems().definitions().require(item.definitionId()).droppable())) return false;
        pending.put(player.getUUID(), new PendingThrow(payload.matchId(), payload.token(), slot,
            current.copy(), player.level().getServer().getTickCount(), null, false, 0));
        return true;
    }

    // Records only the first admitted finish arrival; consuming the item waits for execution.
    public boolean captureFinish(ServerPlayer player, FinishItemThrowPayload payload) {
        PendingThrow charge = pending.get(player.getUUID());
        if (charge == null || charge.token() != payload.token() || !charge.matchId().equals(payload.matchId())) return false;
        if (charge.finishOperation() != null) {
            return charge.finishOperation().equals(payload.operationId()) && charge.entireStack() == payload.entireStack();
        }
        pending.put(player.getUUID(), new PendingThrow(charge.matchId(), charge.token(), charge.slot(), charge.snapshot(),
            charge.startedTick(), payload.operationId(), payload.entireStack(), player.level().getServer().getTickCount()));
        return true;
    }

    public boolean finish(ServerPlayer player, FinishItemThrowPayload payload) {
        PendingThrow charge = pending.get(player.getUUID());
        if (charge == null || charge.token() != payload.token() || !charge.matchId().equals(payload.matchId())
                || !payload.operationId().equals(charge.finishOperation())) return false;
        pending.remove(player.getUUID());
        GameSession session = admittedSession(player, charge.matchId());
        if (session == null || player.getInventory().getSelectedSlot() != charge.slot()) return false;
        ItemStack current = player.getInventory().getItem(charge.slot());
        if (!net.methanium.veiled.item.ItemThrowState.sameStack(charge.snapshot(), current)) return false;
        long elapsed = charge.finishTick() - charge.startedTick();
        if (elapsed < 0 || elapsed > MAX_PENDING_TICKS) return false;
        interactions.dropSelected(player, charge.entireStack(),
            ItemLaunch.charged(player, ItemThrowTuning.stageForTicks(elapsed)));
        return true;
    }

    // Cancellation stays available while item mutations are paused and leaves a tombstone for a delayed begin.
    public void cancel(ServerPlayer player, UUID matchId, long token) {
        PendingThrow charge = pending.get(player.getUUID());
        if (charge != null && charge.token() == token && charge.matchId().equals(matchId)) pending.remove(player.getUUID());
        cancelled.put(player.getUUID(), token);
    }

    public long startedTick(UUID playerId) {
        PendingThrow charge = pending.get(playerId);
        return charge == null ? -1 : charge.startedTick();
    }

    public long finishTick(UUID playerId) {
        PendingThrow charge = pending.get(playerId);
        return charge == null || charge.finishOperation() == null ? -1 : charge.finishTick();
    }

    public void discard(UUID playerId) {
        pending.remove(playerId);
        cancelled.remove(playerId);
    }

    private static GameSession admittedSession(ServerPlayer player, UUID matchId) {
        var manager = ServerRuntime.find(player.level().getServer());
        GameSession session = manager == null ? null : manager.session();
        return GroundItemInteractionPolicy.canInteract(manager, session, player)
            && session.matchId().value().equals(matchId) ? session : null;
    }

    public void cleanup(GameSession session, long tick) {
        UUID activeMatch = session == null ? null : session.matchId().value();
        pending.entrySet().removeIf(entry -> !Objects.equals(entry.getValue().matchId(), activeMatch)
            || tick - entry.getValue().startedTick() > MAX_PENDING_TICKS);
    }

}
