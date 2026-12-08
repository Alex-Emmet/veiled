package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.io.IOException;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.irisshaders.iris.shaderpack.programs.ProgramSet;
import net.methanium.veiled.client.atmosphere.IrisPipelineConstruction;
import net.methanium.veiled.client.atmosphere.IrisStructuralSettings;
import net.methanium.veiled.client.atmosphere.RendererReloadDiagnostics;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.Iris", remap = false)
abstract class IrisReloadTimingMixin {
    @WrapMethod(method = "reload")
    private static void veiled$recordReload(Operation<Void> original) throws IOException {
        String trigger = Iris.shouldResetShaderPackOptionsOnNextReload() ? "reset_options"
            : Iris.getShaderPackOptionQueue().isEmpty() ? "reload" : "apply_options";
        try (var stage = RendererReloadDiagnostics.reload(trigger)) {
            IrisStructuralSettings.beginReload();
            try {
                original.call();
            } catch (Exception failure) {
                IrisStructuralSettings.recordLoadFailure(failure);
                throw failure;
            } finally {
                IrisStructuralSettings.endReload();
            }
            if (Iris.isFallback()) {
                stage.complete("fallback");
            } else if (Iris.getCurrentPack().isEmpty()) {
                stage.complete("shaders_disabled");
            } else {
                stage.complete(Minecraft.getInstance().level == null ? "awaiting_world" : "pipeline_prepared");
            }
        }
    }

    @WrapOperation(method = "reload", at = @At(value = "INVOKE",
        target = "Lnet/irisshaders/iris/Iris;destroyEverything()V"))
    private static void veiled$recordDisposal(Operation<Void> original) {
        try (var stage = RendererReloadDiagnostics.phase("dispose_pipeline")) {
            original.call();
            if (stage != null) stage.complete();
        }
    }

    @WrapOperation(method = "reload", at = @At(value = "INVOKE",
        target = "Lnet/irisshaders/iris/Iris;loadShaderpack()V"))
    private static void veiled$recordLoad(Operation<Void> original) {
        try (var stage = RendererReloadDiagnostics.phase("load_pack")) {
            original.call();
            if (stage != null) {
                stage.complete(Iris.isFallback() ? "fallback" : Iris.getCurrentPack().isEmpty() ? "shaders_disabled" : "pack_loaded");
            }
        }
    }

    @WrapMethod(method = "createPipeline")
    private static WorldRenderingPipeline veiled$recordPreparation(NamespacedId dimension, Operation<WorldRenderingPipeline> original) {
        if (Iris.getCurrentPack().isEmpty()) return original.call(dimension);
        try (var stage = RendererReloadDiagnostics.rendererWork("prepare_pipeline")) {
            var pipeline = original.call(dimension);
            if (pipeline instanceof IrisRenderingPipeline) {
                RendererReloadDiagnostics.preparedPipeline(pipeline);
                stage.complete("pipeline_prepared");
            } else {
                stage.complete("fallback");
            }
            return pipeline;
        }
    }

    @WrapOperation(method = "createPipeline", at = @At(value = "NEW", target =
        "(Lnet/irisshaders/iris/shaderpack/programs/ProgramSet;)Lnet/irisshaders/iris/pipeline/IrisRenderingPipeline;"))
    private static IrisRenderingPipeline veiled$releaseTargetsOnConstructorFailure(ProgramSet programs,
            Operation<IrisRenderingPipeline> original) {
        return IrisPipelineConstruction.create(() -> original.call(programs));
    }
}
