package net.methanium.veiled.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(Minecraft.class)
public abstract class VeiledDisconnectMixin {
    @ModifyArg(method = "disconnectFromWorld", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/gui/Gui;setScreen(Lnet/minecraft/client/gui/screens/Screen;)V"), index = 0)
    private Screen veiled$returnToTitle(Screen screen) {
        return screen instanceof TitleScreen ? screen : new TitleScreen();
    }
}
