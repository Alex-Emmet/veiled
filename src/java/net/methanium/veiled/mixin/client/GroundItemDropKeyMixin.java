package net.methanium.veiled.mixin.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.methanium.veiled.client.CameraViewfinderState;
import net.methanium.veiled.client.item.VeiledItemInputController;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyMapping.class)
public abstract class GroundItemDropKeyMixin {
    @Inject(method = "click", at = @At("HEAD"), cancellable = true)
    private static void veiled$interceptGroundPickup(InputConstants.Key key, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (client.options == null || !client.options.keyDrop.matches(key)) return;
        if (CameraViewfinderState.isAiming() && client.options.keySwapOffhand.matches(key)) return;
        if (VeiledItemInputController.onDropPress(client)) ci.cancel();
    }
}
