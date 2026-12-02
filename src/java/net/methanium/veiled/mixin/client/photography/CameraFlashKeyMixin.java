package net.methanium.veiled.mixin.client.photography;

import net.methanium.veiled.client.photography.*;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.platform.InputConstants;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyMapping.class)
public abstract class CameraFlashKeyMixin {
    @Inject(method = "click", at = @At("HEAD"), cancellable = true)
    private static void veiled$consumeFlashToggle(InputConstants.Key key, CallbackInfo callback) {
        Minecraft client = Minecraft.getInstance();
        if (client.options == null || !client.options.keySwapOffhand.matches(key)
                || !net.methanium.veiled.client.photography.CameraViewfinderState.isAiming()) return;
        net.methanium.veiled.client.photography.CameraViewfinderState.toggleFlash();
        callback.cancel();
    }
}
