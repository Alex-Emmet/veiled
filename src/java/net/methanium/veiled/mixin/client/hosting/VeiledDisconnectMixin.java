package net.methanium.veiled.mixin.client.hosting;

import net.methanium.veiled.client.session.ClientFeatureLifecycles;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class VeiledDisconnectMixin {
    @Inject(method = "disconnect(Lnet/minecraft/client/gui/screens/Screen;ZZ)V", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/Minecraft;dropAllTasks()V", shift = At.Shift.AFTER))
    private void veiled$closePlaySession(CallbackInfo ci) {
        var client = (Minecraft) (Object) this;
        var listener = client.getConnection();
        if (listener != null && ClientRoomSession.disconnected(listener.getConnection())) {
            ClientFeatureLifecycles.connectionClosed(client);
        }
    }

    @Inject(method = "disconnectFromWorld", at = @At("HEAD"))
    private void veiled$leaveRoom(CallbackInfo ci) {
        net.methanium.veiled.client.screen.setup.room.RoomNavigation.beginDisconnect();
    }
    @ModifyArg(method = "disconnectFromWorld", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/gui/Gui;setScreen(Lnet/minecraft/client/gui/screens/Screen;)V"), index = 0)
    private Screen veiled$returnToTitle(Screen screen) {
        return screen instanceof TitleScreen ? screen : new TitleScreen();
    }
}
