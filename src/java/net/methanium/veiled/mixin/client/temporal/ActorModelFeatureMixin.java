package net.methanium.veiled.mixin.client.temporal;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.methanium.veiled.client.atmosphere.temporal.ActorTemporalFrame;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ModelFeatureRenderer.class)
abstract class ActorModelFeatureMixin {
    @WrapMethod(method = "prepareModel")
    private void veiled$scopeActorModel(ModelFeatureRenderer.Submit<?> model, Operation<Void> original) {
        ActorTemporalFrame.beginModel(model);
        try {
            original.call(model);
        } finally {
            ActorTemporalFrame.endModel();
        }
    }
}
