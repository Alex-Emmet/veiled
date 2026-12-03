package net.methanium.veiled.mixin.client.atmosphere;

import net.methanium.veiled.client.atmosphere.scene.ClientRenderView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.gl.program.ProgramUniforms", remap = false)
abstract class IrisRenderViewUniformMixin {
    @Shadow int lastFrame;
    @Shadow long lastTick;
    @Unique private long veiled$view;
    @Unique private boolean veiled$alternate;

    @Inject(method = "update", at = @At("HEAD"))
    private void veiled$refreshViewUniforms(CallbackInfo callback) {
        long view = ClientRenderView.serial();
        if (view == veiled$view) return;

        boolean alternate = ClientRenderView.alternate();
        // Panorama and gameplay can both draw under the same Iris frame number.
        if (alternate || veiled$alternate) {
            lastFrame = -1;
            lastTick = -1;
        }
        veiled$view = view;
        veiled$alternate = alternate;
    }
}
