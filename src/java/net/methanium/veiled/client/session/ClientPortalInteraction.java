package net.methanium.veiled.client.session;

import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.*;

import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

public final class ClientPortalInteraction {
    private ClientPortalInteraction() {}

    public static void register() {
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide() && ClientAudienceState.isLocalOrdinaryObserver() && ClientAudienceState.inObservedMatch()
                    && net.methanium.veiled.world.spatial.ObserverPortalCollisionPolicy.isPassablePortal(level.getBlockState(hit.getBlockPos()))) {
                net.methanium.veiled.client.onboarding.ClientOnboarding.observerPortalEncountered();
                return deny(player, "message.veiled.observe.sneak_through");
            }
            if (!level.isClientSide() || !(level.getBlockState(hit.getBlockPos()).getBlock() instanceof DoorBlock))
                return InteractionResult.PASS;
            var policy = ClientPortalPolicyState.current();
            if (!ClientPortalPolicyState.isMatchWorld((net.minecraft.client.multiplayer.ClientLevel) level))
                return InteractionResult.PASS;
            if (policy == null) return InteractionResult.FAIL;
            var pos = hit.getBlockPos();
            var state = level.getBlockState(pos);
            var lower = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
            if (!ClientPortalPolicyState.known(lower)) return InteractionResult.FAIL;
            var rule = ClientPortalPolicyState.door(lower);
            if (rule == null) return InteractionResult.PASS;
            if (policy.nightLocked()) return deny(player, "message.veiled.portal.night_locked");
            if (policy.administratorBypass()) return InteractionResult.PASS;
            var kind = net.methanium.veiled.item.VeiledItems.kind(player.getItemInHand(hand).getItem());
            if (kind == ItemKind.CROWBAR || kind == ItemKind.LOCKPICK || kind == ItemKind.LANTERN
                    || kind == ItemKind.DOOR_WEDGE || player.isShiftKeyDown() && player.getItemInHand(hand).isEmpty())
                return InteractionResult.SUCCESS;
            if (policy.phase() != MatchPhase.FREE_DAY) return InteractionResult.PASS;
            if (!ClientPortalPolicyState.mayUse(player, rule, level.getBlockState(lower)))
                return deny(player, "message.veiled.portal.access_denied");
            return InteractionResult.SUCCESS;
        });
    }

    private static InteractionResult deny(net.minecraft.world.entity.player.Player player, String key) {
        if (player instanceof net.minecraft.client.player.LocalPlayer) {
            net.methanium.veiled.client.hud.ClientUiState.showInteractionFeedback(net.minecraft.network.chat.Component.translatable(key),
                net.methanium.veiled.config.model.VeiledTicks.seconds(3));
        }
        return InteractionResult.FAIL;
    }
}
