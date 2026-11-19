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
public abstract class PausedParticipantPacketMixin {
    @Shadow public ServerPlayer player;
    // Keep chat, teleport acknowledgements, keepalive and custom read-only requests available.
    @Inject(method = {"handleMovePlayer", "handleMoveVehicle", "handlePlayerInput", "handlePlayerCommand",
        "handlePlayerAbilities", "handlePickItemFromBlock", "handlePickItemFromEntity", "handleUseItem", "handleUseItemOn",
        "handleAttack", "handleInteract", "handleTeleportToEntityPacket", "handleSpectatorAction", "handleChangeGameMode",
        "handlePlayerAction", "handleSetCreativeModeSlot", "handleContainerClick", "handleContainerButtonClick",
        "handlePlaceRecipe", "handleSetCarriedItem"}, at = @At("HEAD"), cancellable = true)
    private void veiled$freezePausedParticipant(CallbackInfo ci) {
        var server = player.level().getServer();
        if (!server.isSameThread()) return;
        var manager = ServerRuntime.find(server);
        if (manager == null || !manager.pausedParticipant(player.getUUID())) return;
        player.inventoryMenu.sendAllDataToRemote();
        ci.cancel();
    }
}
