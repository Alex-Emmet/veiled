package net.methanium.veiled.client.item;

import java.util.UUID;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.CameraViewfinderState;
import net.methanium.veiled.client.ClientAudienceState;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.network.payload.inventory.BeginItemThrowPayload;
import net.methanium.veiled.network.payload.inventory.FinishItemThrowPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

public final class VeiledItemInputController {
    private enum Action { NONE, CONSUMED, CHARGING_THROW }
    private static Action action = Action.NONE;
    private static UUID matchId;
    private static long token;
    private static long nextToken;
    private static int selectedSlot = -1;
    private static ItemStack original = ItemStack.EMPTY;
    private static int chargeTicks;

    private VeiledItemInputController() {}

    public static void register() { ClientTickEvents.END_CLIENT_TICK.register(VeiledItemInputController::tick); }

    public static boolean onDropPress(Minecraft client) {
        if (!ClientMatchItemControls.active() || client.gui.screen() != null) return false;
        if (action != Action.NONE) return true;
        var view = ClientGameState.view();
        if (CameraViewfinderState.isAiming() || view == null || view.phase() != MatchPhase.FREE_DAY
                || ClientAudienceState.observing() || !localPlayerAlive()) {
            action = Action.CONSUMED;
            return true;
        }
        var target = GroundItemTargeting.findNow(client);
        if (target != null) {
            action = Action.CONSUMED;
            GroundItemInput.requestPickup(target);
            return true;
        }
        ItemStack held = client.player.getMainHandItem();
        if (held.isEmpty()) { action = Action.CONSUMED; return true; }
        action = Action.CHARGING_THROW;
        selectedSlot = client.player.getInventory().getSelectedSlot();
        original = held.copy();
        matchId = view.matchId();
        token = ++nextToken;
        chargeTicks = 0;
        ClientPlayNetworking.send(new BeginItemThrowPayload(matchId, token, selectedSlot));
        return true;
    }

    private static void tick(Minecraft client) {
        if (action == Action.NONE) return;
        boolean down = client.options != null && client.options.keyDrop.isDown();
        if (!down) {
            if (action == Action.CHARGING_THROW) finish(client, canContinue(client), client.hasControlDown());
            clearState();
            return;
        }
        if (action == Action.CHARGING_THROW) {
            if (!canContinue(client)) {
                finish(client, false, false);
                clearState();
            } else chargeTicks++;
        }
    }

    private static boolean canContinue(Minecraft client) {
        var view = ClientGameState.view();
        if (client.player == null || client.level == null || client.gui.screen() != null
                || CameraViewfinderState.isAiming() || ClientAudienceState.observing() || view == null
                || view.phase() != MatchPhase.FREE_DAY || !view.matchId().equals(matchId) || !localPlayerAlive()) return false;
        if (client.player.getInventory().getSelectedSlot() != selectedSlot) return false;
        return sameStack(original, client.player.getMainHandItem());
    }

    private static boolean sameStack(ItemStack expected, ItemStack current) {
        return !expected.isEmpty() && !current.isEmpty() && expected.getItem() == current.getItem()
            && expected.getCount() == current.getCount() && expected.getComponents().equals(current.getComponents());
    }

    private static boolean localPlayerAlive() {
        var view = ClientGameState.view();
        return view != null && view.players().stream().anyMatch(player ->
            player.id().equals(view.selfId()) && player.alive());
    }

    private static void finish(Minecraft client, boolean commit, boolean entireStack) {
        if (matchId == null || client.getConnection() == null) return;
        ClientPlayNetworking.send(new FinishItemThrowPayload(matchId, token, commit, entireStack));
    }

    public static boolean charging() { return action == Action.CHARGING_THROW; }
    public static int chargeTicks() { return chargeTicks; }

    public static void reset() {
        if (action == Action.CHARGING_THROW) {
            finish(Minecraft.getInstance(), false, false);
        }
        clearState();
    }

    private static void clearState() {
        action = Action.NONE;
        matchId = null;
        selectedSlot = -1;
        original = ItemStack.EMPTY;
        chargeTicks = 0;
    }
}
