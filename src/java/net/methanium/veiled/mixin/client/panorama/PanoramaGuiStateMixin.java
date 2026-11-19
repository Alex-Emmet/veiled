package net.methanium.veiled.mixin.client.panorama;

import net.minecraft.client.renderer.state.gui.*;
import net.methanium.veiled.client.panorama.PanoramaBackgroundRenderer;
import net.methanium.veiled.client.screen.widgets.GuiTextureLease;
import net.methanium.veiled.client.screen.widgets.GuiTextureLeaseHolder;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiRenderState.class)
public abstract class PanoramaGuiStateMixin implements GuiTextureLeaseHolder {
    @Shadow public PanoramaRenderState panoramaRenderState;
    @Unique private final java.util.Set<GuiTextureLease> veiled$textures =
        java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    @Override public synchronized void veiled$retainTexture(GuiTextureLease lease) {
        if (veiled$textures.add(lease)) lease.retain();
    }
    @Inject(method="reset",at=@At("HEAD"))
    private synchronized void veiled$retireDiscardedFrame(CallbackInfo ci){
        PanoramaBackgroundRenderer.discard(panoramaRenderState);
        veiled$textures.forEach(GuiTextureLease::release);
        veiled$textures.clear();
    }
}
