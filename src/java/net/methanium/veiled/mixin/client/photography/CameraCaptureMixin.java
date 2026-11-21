package net.methanium.veiled.mixin.client.photography;

import net.methanium.veiled.client.photography.CapturePurpose;
import net.methanium.veiled.client.photography.ClientPhotographCapture;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class CameraCaptureMixin {
    // Reads back the completed world of the view whose extraction claimed the request.
    @Inject(method = "renderItemInHand", at = @At("HEAD"))
    private void veiled$captureCompletedWorld(CallbackInfo callback) {
        var purpose = CapturePurpose.of(((GameRenderer) (Object) this).gameRenderState().levelRenderState);
        if (purpose != null && purpose.photograph() != null) ClientPhotographCapture.capture(purpose.photograph());
    }
}
