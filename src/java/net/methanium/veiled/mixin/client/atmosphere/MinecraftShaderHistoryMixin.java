package net.methanium.veiled.mixin.client.atmosphere;

import net.methanium.veiled.client.atmosphere.ClientShaderHistory;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class MinecraftShaderHistoryMixin {
    @Inject(method = "onResourceLoadFinished", at = @At("HEAD"))
    private void veiled$invalidateShaderHistory(CallbackInfo callback) {
        ClientShaderHistory.resourcesReloaded();
    }
}
