package net.methanium.veiled.mixin.client.presentation;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import net.methanium.veiled.client.editor.navigation.PathEditorInput;
import net.methanium.veiled.client.editor.navigation.PathEditorTool;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

public final class PathEditorInputMixins {
    private PathEditorInputMixins() {}

    @Mixin(KeyboardHandler.class)
    public abstract static class Keyboard {
        @Inject(method = "keyPress", at = @At("HEAD"))
        private void veiled$pathKeys(long handle, int action, KeyEvent event, CallbackInfo callback) {
            Minecraft client = Minecraft.getInstance();
            if (handle != 0 && handle == client.getWindow().handle())
                PathEditorInput.transition(client, InputConstants.getKey(event), action);
        }
    }

    @Mixin(MouseHandler.class)
    public abstract static class Mouse {
        @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
        private void veiled$pathScroll(long handle, double horizontal, double vertical, CallbackInfo callback) {
            var client = Minecraft.getInstance();
            if (handle == client.getWindow().handle() && PathEditorTool.scrollSource(client, vertical)) callback.cancel();
        }

        @Inject(method = "onButton", at = @At("HEAD"))
        private void veiled$pathButtons(long handle, MouseButtonInfo button, int action, CallbackInfo callback) {
            Minecraft client = Minecraft.getInstance();
            if (handle != 0 && handle == client.getWindow().handle())
                PathEditorInput.transition(client, InputConstants.Type.MOUSE.getOrCreate(button.button()), action);
        }
    }

    @Mixin(Window.class)
    public abstract static class Focus {
        @Inject(method = "onFocus", at = @At("RETURN"))
        private void veiled$focusChanged(boolean focused, CallbackInfo callback) {
            var client = Minecraft.getInstance();
            if (client != null && client.options != null) PathEditorInput.reconcile(client);
        }
    }

    @Mixin(Gui.class)
    public abstract static class Screens {
        @Inject(method = "setScreen", at = @At("RETURN"))
        private void veiled$screenChanged(Screen screen, CallbackInfo callback) {
            Minecraft client = Minecraft.getInstance();
            if (client.gui.screen() != null) PathEditorTool.screenOpened();
            PathEditorInput.reconcile(client);
        }
    }
}
