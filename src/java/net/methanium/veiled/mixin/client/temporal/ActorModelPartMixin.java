package net.methanium.veiled.mixin.client.temporal;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.methanium.veiled.client.atmosphere.temporal.ActorTemporalFrame;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ModelPart.class)
abstract class ActorModelPartMixin {
    @WrapMethod(method = "compile")
    private void veiled$tagActorVertices(PoseStack.Pose pose, VertexConsumer buffer, int light,
            int overlay, int color, Operation<Void> original) {
        int tag = ActorTemporalFrame.tag((ModelPart) (Object) this, pose.pose());
        if (tag == 0) {
            original.call(pose, buffer, light, overlay, color);
            return;
        }

        var state = CapturedRenderingState.INSTANCE;
        int previous = state.getCurrentRenderedBlockEntity();
        state.setCurrentBlockEntity(tag);
        try {
            original.call(pose, buffer, light, overlay, color);
        } finally {
            state.setCurrentBlockEntity(previous);
        }
    }
}
