package net.methanium.veiled.mixin.client.atmosphere;

import net.methanium.veiled.client.atmosphere.scene.ClientRenderView;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.feature.FeatureRendererType;
import net.minecraft.client.renderer.feature.TextFeatureRenderer;
import net.minecraft.client.renderer.feature.phase.FeatureRenderPhase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.client.renderer.feature.FeatureRenderDispatcher$PhaseSubmitGrouper")
abstract class WaterTextPhaseMixin {
    @Unique private boolean veiled$expectsText;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void veiled$watchWaterText(FeatureRenderDispatcher.PreparedFrame frame, FeatureRenderPhase<?> phase,
            CallbackInfo callback) {
        veiled$expectsText = ClientRenderView.watchesWaterPhase(phase);
    }

    @Inject(method = "addOrExtendGroup", at = @At("HEAD"))
    private void veiled$rejectOtherForwardGeometry(FeatureRendererType<?> type, boolean ordered,
            int from, int to, CallbackInfo callback) {
        if (veiled$expectsText && type != TextFeatureRenderer.TYPE) ClientRenderView.rejectWaterText();
    }
}
