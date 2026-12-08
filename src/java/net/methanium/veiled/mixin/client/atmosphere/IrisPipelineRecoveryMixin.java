package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.backend.opengl.GlProgram;
import java.util.Set;
import net.irisshaders.iris.gl.image.GlImage;
import net.irisshaders.iris.gl.program.ComputeProgram;
import net.irisshaders.iris.gl.shader.ShaderCompileException;
import net.irisshaders.iris.pathways.CenterDepthSampler;
import net.irisshaders.iris.pathways.HorizonRenderer;
import net.irisshaders.iris.pathways.colorspace.ColorSpace;
import net.irisshaders.iris.pathways.colorspace.ColorSpaceConverter;
import net.irisshaders.iris.pathways.colorspace.ColorSpaceFragmentConverter;
import net.irisshaders.iris.pipeline.CompositeRenderer;
import net.irisshaders.iris.pipeline.CustomTextureManager;
import net.irisshaders.iris.pipeline.FinalPassRenderer;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.ShaderLoadingMap;
import net.irisshaders.iris.shadows.ShadowCompositeRenderer;
import net.irisshaders.iris.shadows.ShadowRenderTargets;
import net.irisshaders.iris.targets.RenderTargets;
import net.irisshaders.iris.targets.backed.NativeImageBackedSingleColorTexture;
import net.methanium.veiled.client.atmosphere.IrisColorSpaceResources;
import net.methanium.veiled.client.atmosphere.IrisPipelineConstruction;
import net.methanium.veiled.client.atmosphere.IrisStructuralSettings;
import net.methanium.veiled.client.atmosphere.scene.ClientRenderView;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = IrisRenderingPipeline.class, remap = false)
abstract class IrisPipelineRecoveryMixin {
    @Shadow @Final private CompositeRenderer beginRenderer;
    @Shadow @Final private ComputeProgram[] setup;
    @Shadow @Final private ComputeProgram[] shadowComputes;
    @Shadow @Final private ColorSpaceConverter colorSpaceConverter;
    @Shadow @Final private Set<GlProgram> loadedShaders;

    @ModifyExpressionValue(method = "<init>", at = @At(value = "NEW", target = "net/irisshaders/iris/pipeline/programs/ShaderLoadingMap"))
    private ShaderLoadingMap veiled$trackLoadedShaders(ShaderLoadingMap loading) {
        return IrisPipelineConstruction.tracked(loading, () -> loadedShaders.forEach(GlProgram::close));
    }

    @Inject(method = "destroyShaders", at = @At("RETURN"))
    private void veiled$forgetClosedShaders(CallbackInfo callback) {
        loadedShaders.clear();
    }

    @ModifyExpressionValue(method = {"createSetupComputes", "createShadowComputes"}, at = @At(value = "INVOKE",
        target = "Lnet/irisshaders/iris/gl/program/ProgramBuilder;buildCompute()Lnet/irisshaders/iris/gl/program/ComputeProgram;"))
    private ComputeProgram veiled$trackCompute(ComputeProgram program) {
        return IrisPipelineConstruction.tracked(program, program::destroy);
    }

    @ModifyExpressionValue(method = "<init>", at = @At(value = "NEW",
        target = "net/irisshaders/iris/pathways/colorspace/ColorSpaceFragmentConverter"))
    private ColorSpaceFragmentConverter veiled$trackColorSpaceConverter(ColorSpaceFragmentConverter converter) {
        return IrisPipelineConstruction.tracked(converter, ((IrisColorSpaceResources) converter)::veiled$release);
    }

    @Inject(method = "destroy", at = @At("RETURN"))
    private void veiled$releaseRemainingResources(CallbackInfo callback) {
        beginRenderer.destroy();
        veiled$releasePrograms(setup);
        veiled$releasePrograms(shadowComputes);
        if (colorSpaceConverter instanceof IrisColorSpaceResources resources) resources.veiled$release();
    }

    @Unique
    private static void veiled$releasePrograms(ComputeProgram[] programs) {
        if (programs == null) return;
        for (var program : programs) {
            if (program != null) program.destroy();
        }
    }

    @ModifyExpressionValue(method = "<init>", at = @At(value = "NEW", target = "net/irisshaders/iris/targets/RenderTargets"))
    private RenderTargets veiled$trackRenderTargets(RenderTargets targets) {
        return IrisPipelineConstruction.tracked(targets, targets::destroy);
    }

    @ModifyExpressionValue(method = "<init>", at = @At(value = "NEW", target = "net/irisshaders/iris/pathways/HorizonRenderer"))
    private HorizonRenderer veiled$trackHorizon(HorizonRenderer horizon) {
        return IrisPipelineConstruction.tracked(horizon, horizon::destroy);
    }

    @ModifyExpressionValue(method = "<init>", at = @At(value = "NEW", target = "net/irisshaders/iris/gl/image/GlImage"))
    private GlImage veiled$trackImage(GlImage image) {
        return IrisPipelineConstruction.tracked(image, image::destroy);
    }

    @ModifyExpressionValue(method = "<init>", at = @At(value = "NEW", target = "net/irisshaders/iris/gl/image/GlImage$Relative"))
    private GlImage.Relative veiled$trackRelativeImage(GlImage.Relative image) {
        return IrisPipelineConstruction.tracked(image, image::destroy);
    }

    @ModifyExpressionValue(method = "<init>", at = @At(value = "NEW", target = "net/irisshaders/iris/pipeline/CustomTextureManager"))
    private CustomTextureManager veiled$trackCustomTextures(CustomTextureManager textures) {
        return IrisPipelineConstruction.tracked(textures, textures::destroy);
    }

    @ModifyExpressionValue(method = "<init>", at = @At(value = "NEW",
        target = "net/irisshaders/iris/targets/backed/NativeImageBackedSingleColorTexture"))
    private NativeImageBackedSingleColorTexture veiled$trackPixelTexture(NativeImageBackedSingleColorTexture texture) {
        return IrisPipelineConstruction.tracked(texture, texture::close);
    }

    @ModifyExpressionValue(method = "<init>", at = @At(value = "NEW", target = "net/irisshaders/iris/pathways/CenterDepthSampler"))
    private CenterDepthSampler veiled$trackCenterDepth(CenterDepthSampler sampler) {
        return IrisPipelineConstruction.tracked(sampler, sampler::destroy);
    }

    @ModifyExpressionValue(method = "<init>", at = @At(value = "NEW", target = "net/irisshaders/iris/pipeline/CompositeRenderer"))
    private CompositeRenderer veiled$trackComposite(CompositeRenderer renderer) {
        return IrisPipelineConstruction.tracked(renderer, renderer::destroy);
    }

    @ModifyExpressionValue(method = "<init>", at = @At(value = "NEW", target = "net/irisshaders/iris/shadows/ShadowCompositeRenderer"))
    private ShadowCompositeRenderer veiled$trackShadowComposite(ShadowCompositeRenderer renderer) {
        return IrisPipelineConstruction.tracked(renderer, renderer::destroy);
    }

    @ModifyExpressionValue(method = "<init>", at = @At(value = "NEW", target = "net/irisshaders/iris/pipeline/FinalPassRenderer"))
    private FinalPassRenderer veiled$trackFinalPass(FinalPassRenderer renderer) {
        return IrisPipelineConstruction.tracked(renderer, renderer::destroy);
    }

    @ModifyExpressionValue(method = "lambda$new$2", at = @At(value = "NEW",
        target = "net/irisshaders/iris/shadows/ShadowRenderTargets"))
    private ShadowRenderTargets veiled$trackShadowTargets(ShadowRenderTargets targets) {
        return IrisPipelineConstruction.tracked(targets, targets::destroy);
    }

    @WrapOperation(method = "beginLevelRendering", at = @At(value = "INVOKE", target =
        "Lnet/irisshaders/iris/pathways/colorspace/ColorSpaceConverter;rebuildProgram(IILnet/irisshaders/iris/pathways/colorspace/ColorSpace;)V"))
    private void veiled$rejectFailedColorSpaceRebuild(ColorSpaceConverter converter, int width, int height,
            ColorSpace colorSpace, Operation<Void> original) {
        try {
            original.call(converter, width, height, colorSpace);
        } catch (ShaderCompileException failure) {
            if (ClientRenderView.serial() == 0 || ClientRenderView.alternate()
                    || !IrisStructuralSettings.rejectFirstDraw(this, failure)) throw failure;
        }
    }

    @WrapMethod(method = "finalizeGameRendering")
    private void veiled$finishFirstDraw(Operation<Void> original) {
        // Iris discards the previous converter program before rebuilding it.
        if (IrisStructuralSettings.primaryDrawFailed(this)) return;

        original.call();
        IrisStructuralSettings.primaryFrameRendered(this);
    }
}
