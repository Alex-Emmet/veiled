package net.methanium.veiled.mixin.client.atmosphere;

import java.util.List;
import net.methanium.veiled.client.atmosphere.scene.ClientRenderView;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.feature.FeatureRendererType;
import net.minecraft.client.renderer.feature.QuadParticleFeatureRenderer;
import net.minecraft.client.renderer.feature.TextFeatureRenderer;
import net.minecraft.client.renderer.feature.phase.FeatureRenderPhase;
import net.minecraft.client.renderer.feature.submit.SubmitNode;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.client.renderer.feature.FeatureRenderDispatcher$PhaseSubmitGrouper")
abstract class WaterTextPhaseMixin {
    @Shadow @Final private List<SubmitNode> allSubmits;
    @Unique private boolean veiled$checksCoverage;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void veiled$watchWaterText(FeatureRenderDispatcher.PreparedFrame frame, FeatureRenderPhase<?> phase,
            CallbackInfo callback) {
        veiled$checksCoverage = ClientRenderView.watchesWaterPhase(phase);
    }

    @Inject(method = "addOrExtendGroup", at = @At("HEAD"))
    private void veiled$rejectOtherForwardGeometry(FeatureRendererType<?> type, boolean ordered,
            int from, int to, CallbackInfo callback) {
        if (!veiled$checksCoverage) return;
        if (type == TextFeatureRenderer.TYPE) {
            ClientRenderView.expectWaterText();
            return;
        }
        if (type == QuadParticleFeatureRenderer.TYPE) {
            // Vanilla submits both passes even for particle groups with layers in only one pass.
            for (int index = from; index <= to; index++) {
                if (!(allSubmits.get(index) instanceof QuadParticleFeatureRenderer.Submit submit)
                        || !submit.particles().isEmpty() && submit.particles().layers().stream()
                        .anyMatch(layer -> layer.translucent() == submit.translucent())) {
                    ClientRenderView.rejectWaterText();
                    return;
                }
            }
            return;
        }
        ClientRenderView.rejectWaterText();
    }
}
