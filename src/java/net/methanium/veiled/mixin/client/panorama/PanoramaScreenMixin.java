package net.methanium.veiled.mixin.client.panorama;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.methanium.veiled.client.panorama.*;
import net.methanium.veiled.client.screen.RoomNavigation;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Screen.class)
public abstract class PanoramaScreenMixin {
    @Shadow public int width;
    @Shadow public int height;
    @Inject(method="extractBackground",at=@At("HEAD"),cancellable=true)
    private void veiled$roomBackground(GuiGraphicsExtractor graphics,int x,int y,float delta,CallbackInfo ci){
        if(!RoomNavigation.required())return;
        PanoramaBackgroundRenderer.extract(graphics,width,height,ClientPanoramas.roomReference(),0,0);
        graphics.fill(0,0,width,height,0x70000000);ci.cancel();
    }
}
