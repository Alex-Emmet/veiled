package net.methanium.veiled.server.item;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.item.ItemLocation;
import net.methanium.veiled.item.ItemThrowTuning;
import net.methanium.veiled.network.payload.inventory.BeginItemThrowPayload;
import net.methanium.veiled.network.payload.inventory.FinishItemThrowPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

public final class MatchThrowService {
    private static final long MAX_PENDING_TICKS = 20 * 60;

    private record PendingThrow(UUID matchId, long token, int slot, ItemStack snapshot, long startedTick) {}

    private final Map<UUID, PendingThrow> pending = new HashMap<>();
    private final ItemStackAdapter stacks = new ItemStackAdapter();
    private final GroundItemInteractionService interactions = new GroundItemInteractionService();

    public void begin(ServerPlayer player, BeginItemThrowPayload payload) {
        pending.remove(player.getUUID());
        var manager = ServerRuntime.find(player.level().getServer());
        GameSession session = manager == null ? null : manager.session();
        if (!GroundItemInteractionPolicy.canInteract(manager, session, player)
                || !session.matchId().value().equals(payload.matchId())
                || !livingParticipant(session, player)) return;
        int slot = player.getInventory().getSelectedSlot();
        if (slot != payload.selectedSlot() || slot < 0 || slot >= 9) return;
        ItemStack current = player.getInventory().getItem(slot);
        if (current.isEmpty()) return;
        var identity = stacks.inspectCurrent(current, session.matchId().value(), session.items());
        if (identity.identity() == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM) return;
        var item = identity.item();
        if (item != null && (!item.location().equals(new ItemLocation.Held(player.getUUID(), slot))
                || !session.items().controls(player.getUUID(), item.id())
                || !session.itemSystems().definitions().require(item.definitionId()).droppable())) return;
        pending.put(player.getUUID(), new PendingThrow(payload.matchId(), payload.token(), slot,
            current.copy(), player.level().getServer().getTickCount()));
    }

    public void finish(ServerPlayer player, FinishItemThrowPayload payload) {
        PendingThrow charge = pending.get(player.getUUID());
        if (charge == null || charge.token() != payload.token() || !charge.matchId().equals(payload.matchId())) return;
        pending.remove(player.getUUID());
        if (!payload.commit()) return;
        var manager = ServerRuntime.find(player.level().getServer());
        GameSession session = manager == null ? null : manager.session();
        if (!GroundItemInteractionPolicy.canInteract(manager, session, player)
                || !session.matchId().value().equals(charge.matchId())
                || !livingParticipant(session, player)
                || player.getInventory().getSelectedSlot() != charge.slot()) return;
        ItemStack current = player.getInventory().getItem(charge.slot());
        if (!sameStack(charge.snapshot(), current)) return;
        long elapsed = player.level().getServer().getTickCount() - charge.startedTick();
        if (elapsed < 0 || elapsed > MAX_PENDING_TICKS) return;
        interactions.dropSelected(player, payload.entireStack(),
            ItemLaunch.charged(player, ItemThrowTuning.stageForTicks(elapsed)));
    }

    public void discard(UUID playerId) { pending.remove(playerId); }

    public void cleanup(GameSession session, long tick) {
        UUID activeMatch = session == null ? null : session.matchId().value();
        pending.entrySet().removeIf(entry -> !Objects.equals(entry.getValue().matchId(), activeMatch)
            || tick - entry.getValue().startedTick() > MAX_PENDING_TICKS);
    }

    private static boolean sameStack(ItemStack expected, ItemStack current) {
        return !expected.isEmpty() && !current.isEmpty() && expected.getItem() == current.getItem()
            && expected.getCount() == current.getCount() && expected.getComponents().equals(current.getComponents());
    }

    private static boolean livingParticipant(GameSession session, ServerPlayer player) {
        var participant = session.findPlayer(player.getUUID());
        return participant != null && participant.alive();
    }
}
