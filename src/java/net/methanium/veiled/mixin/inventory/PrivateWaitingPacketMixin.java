package net.methanium.veiled.mixin.inventory;

import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
public abstract class PrivateWaitingPacketMixin {
    @Shadow public ServerPlayer player;

    // Leave teleport confirmations, keepalive, chat and custom networking on their normal paths.
    @Inject(method = {"handleMovePlayer", "handleMoveVehicle", "handlePlayerInput",
        "handlePlayerCommand", "handlePlayerAbilities", "handlePickItemFromBlock",
        "handlePickItemFromEntity", "handleUseItem", "handleUseItemOn", "handleAttack", "handleInteract",
        "handleTeleportToEntityPacket", "handleSpectatorAction", "handleChangeGameMode"}, at = @At("HEAD"), cancellable = true)
    private void veiled$confineWaitingPlayer(CallbackInfo ci) {
        var server = player.level().getServer();
        // Packet handlers execute once on the network thread and again on the server executor.
        if (!server.isSameThread()) return;
        var manager = ServerRuntime.find(server);
        if (manager == null || !manager.privateWaitingRestricted(player)) return;
        ci.cancel();
    }

    @Inject(method = {"handlePlayerAction", "handleSetCreativeModeSlot", "handleContainerClick", "handleContainerButtonClick",
        "handlePlaceRecipe", "handleSetCarriedItem"}, at = @At("HEAD"), cancellable = true)
    private void veiled$resynchronizeWaitingInventory(CallbackInfo ci) {
        var server = player.level().getServer();
        if (!server.isSameThread()) return;
        var manager = ServerRuntime.find(server);
        if (manager != null && manager.privateWaitingRestricted(player)) {
            player.inventoryMenu.sendAllDataToRemote();
            ci.cancel();
        }
    }
}
