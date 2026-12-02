package net.methanium.veiled.mixin.client.presentation;

import net.methanium.veiled.client.hud.*;
import net.methanium.veiled.client.photography.*;

import net.minecraft.client.Minecraft;
import net.methanium.veiled.client.editor.navigation.PathEditorInput;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import net.minecraft.world.entity.Entity;
import net.methanium.veiled.client.photography.CameraViewfinderState;
import net.methanium.veiled.client.hud.PointingNomination;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
public abstract class PointingNominationMixin {
    @Inject(method = "handleKeybinds", at = @At("HEAD"))
    private void veiled$cameraAttackInput(CallbackInfo callback) {
        Minecraft client = (Minecraft) (Object) this;
        PathEditorInput.drain(client);
        if (PathEditorInput.suppressesAttack(client) || !CameraViewfinderState.isCameraUseActive(client) || client.gui.screen() != null) return;
        // Vanilla discards attack clicks while an item is being used.
        while (client.options.keyAttack.consumeClick()) CameraViewfinderState.shutter(client);
    }

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void veiled$nominatePointedPlayer(CallbackInfoReturnable<Boolean> callback) {
        Minecraft client = (Minecraft) (Object) this;
        if (PathEditorInput.suppressesAttack(client) || PointingNomination.interceptAttack(client)) callback.setReturnValue(false);
    }

    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void veiled$preventPathUse(CallbackInfo callback) {
        if (PathEditorInput.suppressesUse((Minecraft) (Object) this)) callback.cancel();
    }

    @ModifyVariable(method = "continueAttack", at = @At("HEAD"), argsOnly = true)
    private boolean veiled$releaseBlockDuringPathTool(boolean attacking) {
        return attacking && !PathEditorInput.suppressesAttack((Minecraft) (Object) this);
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void veiled$preventPointingAttack(boolean attacking, CallbackInfo callback) {
        Minecraft client = (Minecraft) (Object) this;
        if (CameraViewfinderState.isCameraUseActive(client)
                || PointingNomination.suppressAttack(client)) callback.cancel();
    }

    @Inject(method = "shouldEntityAppearGlowing", at = @At("HEAD"), cancellable = true)
    private void veiled$highlightPointedPlayer(Entity entity, CallbackInfoReturnable<Boolean> callback) {
        if (PointingNomination.highlighted(entity)) callback.setReturnValue(true);
    }
}
