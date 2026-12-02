package net.methanium.veiled.mixin.inventory;

import net.methanium.veiled.server.item.physical.*;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.item.ItemEntity;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.lobby.LobbyInteractionPolicy;
import net.methanium.veiled.server.lobby.LobbyInteractionPolicy.Action;
import net.methanium.veiled.server.item.physical.GroundItemInteractionService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
public abstract class VeiledItemDropMixin {
    @Inject(method = "drop(Z)V", at = @At("HEAD"), cancellable = true)
    private void veiled$dropSelectedMatchItem(boolean entireStack, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        var manager = ServerRuntime.find(player.level().getServer());
        if (veiled$blocksDrop(manager, player)) { ci.cancel(); return; }
        if (manager == null || !manager.isActiveMatchLevel(player.level())) return;
        ci.cancel();
        try {
            new GroundItemInteractionService().dropSelected(player, entireStack);
        } catch (net.methanium.veiled.game.items.item.transaction.ItemCommitFailureException failure) {
            net.methanium.veiled.network.VeiledNetworking.sendFailure(player, "drop_match_item", failure);
        }
    }

    @Inject(method = "drop(Lnet/minecraft/world/item/ItemStack;ZLnet/minecraft/util/Prediction;)Lnet/minecraft/world/entity/item/ItemEntity;",
        at = @At("HEAD"), cancellable = true)
    private void veiled$guardUnmanagedMatchDrop(ItemStack stack, boolean thrown, net.minecraft.util.Prediction prediction,
            CallbackInfoReturnable<ItemEntity> cir) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        var manager = ServerRuntime.find(player.level().getServer());
        if (veiled$blocksDrop(manager, player)) { cir.setReturnValue(null); return; }
        if (manager == null || !manager.isActiveMatchLevel(player.level())) return;
        if (net.methanium.veiled.item.VeiledItems.kind(stack.getItem()) != null
                || stack.has(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE)) cir.setReturnValue(null);
    }

    @Unique
    private static boolean veiled$blocksDrop(GameManager manager, ServerPlayer player) {
        return manager != null && (LobbyInteractionPolicy.denies(manager, player, Action.DROP_ITEM)
            || manager.privateWaitingRestricted(player));
    }
}
