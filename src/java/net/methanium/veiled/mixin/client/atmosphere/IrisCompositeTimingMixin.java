package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gl.program.ComputeProgram;
import net.methanium.veiled.client.atmosphere.IrisGpuTimingAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.CompositeRenderer", remap = false)
abstract class IrisCompositeTimingMixin {
    @Unique private String veiled$pass;
    @Unique private int veiled$dispatch;

    @WrapOperation(method = "renderAll", at = @At(value = "INVOKE",
        target = "Lnet/irisshaders/iris/gl/GLDebug;pushGroup(ILjava/lang/String;)V", ordinal = 1))
    private void veiled$namePass(int group, String name, Operation<Void> push) {
        veiled$pass = name;
        veiled$dispatch = 0;
        push.call(group, name);
    }

    @WrapOperation(method = "renderAll", at = @At(value = "INVOKE",
        target = "Lnet/irisshaders/iris/gl/program/ComputeProgram;dispatch(FF)V"))
    private void veiled$timeDispatch(ComputeProgram program, float width, float height, Operation<Void> dispatch) {
        var timings = Iris.getPipelineManager().getPipelineNullable() instanceof IrisGpuTimingAccess access
            ? access.veiled$gpuTimings() : null;
        if (timings == null || !timings.sampleFrame()) dispatch.call(program, width, height);
        else timings.measurePass(veiled$pass + " dispatch " + veiled$dispatch++, () -> dispatch.call(program, width, height));
    }

    @WrapOperation(method = "renderAll", at = @At(value = "INVOKE",
        target = "Lcom/mojang/renderpearl/backend/opengl/GlStateManager;_drawElements(IIIJ)V"))
    private void veiled$timeDraw(int mode, int count, int type, long index, Operation<Void> draw) {
        var timings = Iris.getPipelineManager().getPipelineNullable() instanceof IrisGpuTimingAccess access
            ? access.veiled$gpuTimings() : null;
        if (timings == null || !timings.sampleFrame()) draw.call(mode, count, type, index);
        else timings.measurePass(veiled$pass + " draw", () -> draw.call(mode, count, type, index));
    }
}
