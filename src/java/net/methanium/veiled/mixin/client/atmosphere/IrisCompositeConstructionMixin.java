package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.util.ArrayList;
import java.util.List;
import net.irisshaders.iris.gl.GlResource;
import net.irisshaders.iris.gl.program.ComputeProgram;
import net.irisshaders.iris.gl.program.Program;
import net.irisshaders.iris.pipeline.CompositeRenderer;
import net.irisshaders.iris.pipeline.FinalPassRenderer;
import net.irisshaders.iris.shadows.ShadowCompositeRenderer;
import net.methanium.veiled.client.atmosphere.IrisPipelineConstruction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Programs built before a later pass fails to compile have no owner yet, so construction cleanup tracks each one.
@Mixin(value = {CompositeRenderer.class, FinalPassRenderer.class, ShadowCompositeRenderer.class}, remap = false)
abstract class IrisCompositeConstructionMixin {
    @Unique private List<Runnable> veiled$ownedCleanup;

    @ModifyExpressionValue(method = "createProgram", at = @At(value = "INVOKE",
        target = "Lnet/irisshaders/iris/gl/program/ProgramBuilder;build()Lnet/irisshaders/iris/gl/program/Program;"))
    private Program veiled$trackProgram(Program program) {
        veiled$track(program);
        return program;
    }

    @ModifyExpressionValue(method = "createComputes", at = @At(value = "INVOKE",
        target = "Lnet/irisshaders/iris/gl/program/ProgramBuilder;buildCompute()Lnet/irisshaders/iris/gl/program/ComputeProgram;"))
    private ComputeProgram veiled$trackCompute(ComputeProgram program) {
        veiled$track(program);
        return program;
    }

    // A completed renderer owns its programs through destroy(); other cleanup, such as lazily built shadow targets, stays tracked.
    @Inject(method = "<init>", at = @At("RETURN"))
    private void veiled$releaseConstruction(CallbackInfo callback) {
        if (veiled$ownedCleanup == null) return;
        veiled$ownedCleanup.forEach(IrisPipelineConstruction::untrack);
        veiled$ownedCleanup = null;
    }

    @Unique
    private void veiled$track(GlResource program) {
        if (program == null) return;
        Runnable destroy = program::destroy;
        if (veiled$ownedCleanup == null) veiled$ownedCleanup = new ArrayList<>();
        veiled$ownedCleanup.add(destroy);
        IrisPipelineConstruction.track(destroy);
    }
}
