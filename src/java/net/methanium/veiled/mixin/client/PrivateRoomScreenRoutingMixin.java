package net.methanium.veiled.mixin.client;

import net.methanium.veiled.client.screen.RoomNavigation;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Gui.class)
public abstract class PrivateRoomScreenRoutingMixin {
    @ModifyVariable(method = "setScreen", at = @At("HEAD"), argsOnly = true)
    private Screen veiled$routePrivateRoom(Screen requested) { return RoomNavigation.route(requested); }
    @Inject(method = "isPausing", at = @At("RETURN"), cancellable = true)
    private void veiled$keepRoomTicking(CallbackInfoReturnable<Boolean> cir) {
        if (RoomNavigation.required()) cir.setReturnValue(false);
    }
}
