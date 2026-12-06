package net.methanium.veiled.mixin.client.atmosphere.settings;

import net.irisshaders.iris.gui.NavigationController;
import net.irisshaders.iris.gui.screen.ShaderPackScreen;
import net.methanium.veiled.client.atmosphere.IrisShaderOptionsAccess;
import net.methanium.veiled.client.atmosphere.RendererAppearanceScreen;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(value = NavigationController.class, remap = false)
abstract class IrisAppearanceNavigationMixin {
    @Inject(method = "open", at = @At("HEAD"), cancellable = true)
    private void veiled$openAppearance(String screenId, CallbackInfo callback) {
        if (!RendererAppearanceScreen.IRIS_SCREEN_ID.equals(screenId) || !IrisShaderOptionsAccess.hasActiveHostSettings()) return;

        var gui = Minecraft.getInstance().gui;
        if (gui.screen() instanceof ShaderPackScreen shaderSettings) {
            gui.setScreen(new RendererAppearanceScreen(shaderSettings));
            callback.cancel();
        }
    }
}
