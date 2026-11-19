package net.methanium.veiled.mixin.observer;

import net.methanium.veiled.server.item.inventory.*;

import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.item.inventory.ObserverReferenceMutationPolicy;
import net.methanium.veiled.server.observer.ObserverToolkitService;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.player.Inventory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ObserverReferenceInventoryMixin {
    @Shadow public ServerPlayer player;

    @Unique private ObserverToolkitService veiled$toolkit() {
        if (!player.level().getServer().isSameThread()) return null;
        var manager = ServerRuntime.find(player.level().getServer());
        return manager == null ? null : manager.observerLifecycle().toolkit();
    }

    @Unique private void veiled$reject(ObserverToolkitService toolkit, CallbackInfo ci) {
        ci.cancel();
        toolkit.markDirty(player.getUUID());
        try { toolkit.reconcileBoundSlots(player); }
        catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.debug("Observer toolkit reconciliation will retry", failure);
        }
        player.containerMenu.sendAllDataToRemote();
        if (player.containerMenu != player.inventoryMenu) player.inventoryMenu.sendAllDataToRemote();
    }

    @Inject(method = "handleContainerClick", at = @At("HEAD"), cancellable = true)
    private void veiled$containerClick(ServerboundContainerClickPacket packet, CallbackInfo ci) {
        var toolkit = veiled$toolkit();
        var binding = toolkit == null ? null : toolkit.binding(player.getUUID());
        if (binding != null && ObserverReferenceMutationPolicy.containerClick(player, binding, packet)) veiled$reject(toolkit, ci);
    }

    @Inject(method = "handlePlayerAction", at = @At("HEAD"), cancellable = true)
    private void veiled$swapHands(ServerboundPlayerActionPacket packet, CallbackInfo ci) {
        if (packet.getAction() != ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND) return;
        var toolkit = veiled$toolkit();
        var binding = toolkit == null ? null : toolkit.binding(player.getUUID());
        if (binding == null) return;
        var inventory = player.getInventory();
        if (inventory.getSelectedSlot() == binding.slot()
                || ObserverReferenceMutationPolicy.reference(inventory.getSelectedItem(), binding)
                || ObserverReferenceMutationPolicy.reference(inventory.getItem(Inventory.SLOT_OFFHAND), binding))
            veiled$reject(toolkit, ci);
    }

    @Inject(method = "handleSetCreativeModeSlot", at = @At("HEAD"), cancellable = true)
    private void veiled$creativeSlot(ServerboundSetCreativeModeSlotPacket packet, CallbackInfo ci) {
        var toolkit = veiled$toolkit();
        var binding = toolkit == null ? null : toolkit.binding(player.getUUID());
        if (binding == null) return;
        int index = packet.slotNum();
        boolean protectedSlot = index >= 0 && index < player.inventoryMenu.slots.size()
            && (ObserverReferenceMutationPolicy.reserved(player, binding, player.inventoryMenu.getSlot(index))
                || ObserverReferenceMutationPolicy.reference(player.inventoryMenu.getSlot(index).getItem(), binding));
        if (protectedSlot || ObserverReferenceMutationPolicy.reference(packet.itemStack(), binding)) veiled$reject(toolkit, ci);
    }

    @Inject(method = "handleContainerClose", at = @At("HEAD"))
    private void veiled$menuClosed(CallbackInfo ci) {
        var toolkit = veiled$toolkit();
        if (toolkit != null) toolkit.markDirty(player.getUUID());
    }
}
