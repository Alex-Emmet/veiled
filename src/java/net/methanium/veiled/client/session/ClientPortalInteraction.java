package net.methanium.veiled.client.session;

import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.*;

import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.methanium.veiled.block.MountedDeviceEntity;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.item.VeiledItems;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;

public final class ClientPortalInteraction {
    private ClientPortalInteraction() {}

    public static void register() {
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!level.isClientSide()) return InteractionResult.PASS;

            var pos = hit.getBlockPos();
            var state = level.getBlockState(pos);
            if (ClientAudienceState.isLocalOrdinaryObserver() && ClientAudienceState.inObservedMatch()
                    && net.methanium.veiled.world.spatial.ObserverPortalCollisionPolicy.isPassablePortal(state)) {
                net.methanium.veiled.client.onboarding.ClientOnboarding.observerPortalEncountered();
                return deny(player, "message.veiled.observe.sneak_through");
            }
            if (!(state.getBlock() instanceof DoorBlock)) return InteractionResult.PASS;

            var lower = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
            var policy = ClientPortalPolicyState.current();
            var stack = player.getItemInHand(hand);
            var kind = VeiledItems.kind(stack.getItem());
            if (!level.getEntitiesOfClass(MountedDeviceEntity.class, new AABB(lower),
                    device -> device.isWedge() && device.blockPosition().equals(lower)).isEmpty()) {
                if (policy != null && policy.nightLocked() && ClientPortalPolicyState.door(lower) != null)
                    return deny(player, "message.veiled.portal.night_locked");
                if (kind == ItemKind.LANTERN && stack.has(VeiledItems.ITEM_INSTANCE)) return InteractionResult.SUCCESS;
                return deny(player, "message.veiled.device.wedge_held");
            }

            if (!ClientPortalPolicyState.isMatchWorld((net.minecraft.client.multiplayer.ClientLevel) level))
                return InteractionResult.PASS;
            if (policy == null) return InteractionResult.FAIL;
            boolean wedge = kind == ItemKind.DOOR_WEDGE && stack.has(VeiledItems.ITEM_INSTANCE);

            if (!wedge && !ClientPortalPolicyState.known(lower)) return InteractionResult.FAIL;
            var rule = ClientPortalPolicyState.door(lower);
            if (rule == null && !wedge) return InteractionResult.PASS;
            if (policy.nightLocked()) return deny(player, "message.veiled.portal.night_locked");
            if (policy.administratorBypass()) return InteractionResult.PASS;
            if (wedge || kind == ItemKind.CROWBAR || kind == ItemKind.LOCKPICK || kind == ItemKind.LANTERN)
                return InteractionResult.SUCCESS;
            if (policy.phase() != MatchPhase.FREE_DAY) return InteractionResult.PASS;
            if (!ClientPortalPolicyState.mayUse(player, rule, pos.equals(lower) ? state : level.getBlockState(lower)))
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
