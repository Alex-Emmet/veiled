package net.methanium.veiled.client;

import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

public final class ClientPortalInteraction {
    private ClientPortalInteraction() {}

    public static void register() {
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!level.isClientSide() || !(level.getBlockState(hit.getBlockPos()).getBlock() instanceof DoorBlock))
                return InteractionResult.PASS;
            var policy = ClientPortalPolicyState.current();
            if (!ClientPortalPolicyState.isMatchWorld((net.minecraft.client.multiplayer.ClientLevel) level))
                return InteractionResult.PASS;
            if (policy == null) return InteractionResult.FAIL;
            var pos = hit.getBlockPos();
            var state = level.getBlockState(pos);
            var lower = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
            var rule = ClientPortalPolicyState.door(lower);
            if (rule == null) return InteractionResult.PASS;
            if (policy.nightLocked()) return deny(player, "message.veiled.portal.night_locked");
            var kind = net.methanium.veiled.item.VeiledItems.kind(player.getItemInHand(hand).getItem());
            if (kind == net.methanium.veiled.game.item.ItemKind.CROWBAR
                    || kind == net.methanium.veiled.game.item.ItemKind.LOCKPICK
                    || kind == net.methanium.veiled.game.item.ItemKind.LANTERN)
                return InteractionResult.SUCCESS;
            if (!ClientPortalPolicyState.mayUse(player, rule, level.getBlockState(lower)))
                return deny(player, "message.veiled.portal.access_denied");
            return InteractionResult.SUCCESS;
        });
    }

    private static InteractionResult deny(net.minecraft.world.entity.player.Player player, String key) {
        if (player instanceof net.minecraft.client.player.LocalPlayer) {
            net.methanium.veiled.client.hud.ClientUiState.showInteractionFeedback(net.minecraft.network.chat.Component.translatable(key),
                net.methanium.veiled.config.VeiledTicks.seconds(3));
        }
        return InteractionResult.FAIL;
    }
}
