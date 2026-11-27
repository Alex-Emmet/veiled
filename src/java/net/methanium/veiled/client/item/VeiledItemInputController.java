package net.methanium.veiled.client.item;

import net.methanium.veiled.client.photography.*;
import net.methanium.veiled.client.session.*;

import java.util.UUID;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.methanium.veiled.client.photography.CameraViewfinderState;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.network.ClientGameplayOutbox;
import net.methanium.veiled.client.network.ClientItemRequestIds;
import net.methanium.veiled.client.network.ClientParticipantRequests;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Context;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import net.methanium.veiled.network.payload.inventory.BeginItemThrowPayload;
import net.methanium.veiled.network.payload.inventory.CancelItemThrowPayload;
import net.methanium.veiled.network.payload.inventory.FinishItemThrowPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

public final class VeiledItemInputController {
    private enum Action { NONE, CONSUMED, CHARGING_THROW }
    private static Action action = Action.NONE;
    private static UUID matchId;
    private static long token;
    private static long nextToken;
    private static UUID beginOperation;
    private static int selectedSlot = -1;
    private static ItemStack original = ItemStack.EMPTY;
    private static int chargeTicks;

    private VeiledItemInputController() {}

    public static void register() { ClientTickEvents.END_CLIENT_TICK.register(VeiledItemInputController::tick); }

    public static boolean onDropPress(Minecraft client) {
        if (!ClientMatchItemControls.active() || client.gui.screen() != null) return false;
        if (action != Action.NONE) return true;
        var view = ClientGameState.view();
        if (CameraViewfinderState.isAiming() || view == null || ClientAudienceState.observing()) {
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
        UUID nonce = ClientGameplayOutbox.nonce();
        int slot = client.player.getInventory().getSelectedSlot();
        long chargeToken = ++nextToken;
        UUID operation = ClientItemRequestIds.create();
        if (nonce == null || !ClientParticipantRequests.send(Family.THROW_BEGIN, new Context.Match(view.matchId()), operation,
                new BeginItemThrowPayload(nonce, operation, view.matchId(), chargeToken, slot), result -> {}, () -> {}).submitted()) {
            action = Action.CONSUMED;
            return true;
        }

        action = Action.CHARGING_THROW;
        selectedSlot = slot;
        original = held.copy();
        matchId = view.matchId();
        token = chargeToken;
        beginOperation = operation;
        chargeTicks = 0;
        net.methanium.veiled.client.onboarding.OnboardingExposure.itemThrowStarted(matchId);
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
                || !view.matchId().equals(matchId)) return false;
        if (client.player.getInventory().getSelectedSlot() != selectedSlot) return false;
        return net.methanium.veiled.item.ItemThrowState.sameStack(original, client.player.getMainHandItem());
    }

    // A release while begin is unresolved cancels, so a delayed begin can never start a charge after release.
    private static void finish(Minecraft client, boolean commit, boolean entireStack) {
        UUID nonce = ClientGameplayOutbox.nonce();
        if (matchId == null || client.getConnection() == null || nonce == null) return;
        var context = new Context.Match(matchId);
        boolean beginUnresolved = beginOperation != null && ClientParticipantRequests.pending(Family.THROW_BEGIN, context, beginOperation);
        UUID operation = ClientItemRequestIds.create();
        if (commit && !beginUnresolved) {
            ClientParticipantRequests.send(Family.THROW_FINISH, context, operation,
                new FinishItemThrowPayload(nonce, operation, matchId, token, entireStack), result -> {}, () -> {});
            return;
        }
        if (beginUnresolved) ClientParticipantRequests.abandon(Family.THROW_BEGIN, context, beginOperation);
        ClientParticipantRequests.send(Family.THROW_CANCEL, context, operation,
            new CancelItemThrowPayload(nonce, operation, matchId, token), result -> {}, () -> {});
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
        beginOperation = null;
        selectedSlot = -1;
        original = ItemStack.EMPTY;
        chargeTicks = 0;
    }
}
