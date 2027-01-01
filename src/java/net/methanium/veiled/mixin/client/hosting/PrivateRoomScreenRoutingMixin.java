package net.methanium.veiled.mixin.client.hosting;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
public abstract class PrivateRoomScreenRoutingMixin {
    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true, order = 900)
    private void veiled$acceptInventoryResponse(Screen requested, CallbackInfo ci) {
        if (!net.methanium.veiled.client.observer.ClientObserverInventory.acceptScreen(net.minecraft.client.Minecraft.getInstance(), requested)) { ci.cancel(); return; }
        if (!net.methanium.veiled.client.session.ClientVeiledInventory.acceptScreen(net.minecraft.client.Minecraft.getInstance(), requested)) ci.cancel();
    }
    @ModifyVariable(method = "setScreen", at = @At("HEAD"), argsOnly = true)
    private Screen veiled$routePrivateRoom(Screen requested) { return RoomNavigation.route(requested); }
    @Inject(method = "extractRenderState", at = @At("HEAD"))
    private void veiled$refreshBeforeScreenSelection(CallbackInfo ci) {
        net.methanium.veiled.client.session.ClientUiRefresh.flush(net.minecraft.client.Minecraft.getInstance());
    }
    @Redirect(method = "extractRenderState", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/gui/screens/Screen;extractRenderStateWithTooltipAndSubtitles(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V"))
    private void veiled$composeRoom(Screen screen, net.minecraft.client.gui.GuiGraphicsExtractor graphics, int x, int y, float delta) {
        net.methanium.veiled.client.panorama.RoomPresentation.extract(screen, graphics);
        if (!net.methanium.veiled.client.hosting.HostOpeningScreen.coverLoading(screen, graphics))
            screen.extractRenderStateWithTooltipAndSubtitles(graphics, x, y, delta);
    }
    @Inject(method = "setScreen", at = @At("RETURN"))
    private void veiled$recordScreenChange(Screen requested, CallbackInfo ci) {
        net.methanium.veiled.client.session.ClientVeiledInventory.screenChanged(((Gui)(Object)this).screen());
        net.methanium.veiled.client.observer.ClientObserverInventory.screenChanged(((Gui)(Object)this).screen());
        net.methanium.veiled.client.photography.ClientPhotoViewer.screenChanged(((Gui)(Object)this).screen());
        RoomNavigation.screenChanged(((Gui)(Object)this).screen());
        net.methanium.veiled.client.onboarding.ClientOnboarding.screenChanged(((Gui)(Object)this).screen());
        net.methanium.veiled.client.diagnostics.ClientUiOpening.installed(((Gui)(Object)this).screen());
    }
    @Inject(method = "isPausing", at = @At("RETURN"), cancellable = true)
    private void veiled$keepRoomTicking(CallbackInfoReturnable<Boolean> cir) {
        if (RoomNavigation.required()) cir.setReturnValue(false);
    }
}
