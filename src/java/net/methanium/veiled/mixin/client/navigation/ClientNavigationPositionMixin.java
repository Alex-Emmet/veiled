package net.methanium.veiled.mixin.client.navigation;

import net.methanium.veiled.client.navigation.ClientNavigationService;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public abstract class ClientNavigationPositionMixin {
    @Inject(method = "handleMovePlayer", at = @At("RETURN"))
    private void veiled$positionCorrected(CallbackInfo callback) {
        ClientNavigationService.positionCorrected();
    }
}
