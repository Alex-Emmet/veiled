package net.methanium.veiled.client.boundary;

import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import net.fabricmc.loader.api.FabricLoader;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.vertices.ImmediateState;
import net.methanium.veiled.client.navigation.NavigationSurfaceRenderer;
import net.methanium.veiled.client.atmosphere.temporal.ClientTemporalFrame;
import net.methanium.veiled.client.atmosphere.temporal.GuidanceTemporalUniform;
import net.methanium.veiled.client.atmosphere.temporal.IrisTemporalTargets;
import net.methanium.veiled.mixin.client.temporal.GuidanceRenderPassAccess;
import org.lwjgl.opengl.GL30C;

public final class IrisGuidancePass {
    private static final boolean IRIS_LOADED = FabricLoader.getInstance().isModLoaded("iris");

    private IrisGuidancePass() {}

    public static void render(RenderPass pass) {
        if (!IRIS_LOADED || !IrisPass.render(pass)) {
            draw(pass);
        }
    }

    private static void draw(RenderPass pass) {
        BoundaryRenderer.render(pass);
        NavigationSurfaceRenderer.render(pass);
    }

    private static final class IrisPass {
        private static boolean render(RenderPass pass) {
            if (!(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline)
                || !pipeline.shouldOverrideShaders()) {
                return false;
            }

            var previousPipeline = ((GuidanceRenderPassAccess) pass).veiled$boundPipeline();
            int previousDraw = GL30C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
            int previousRead = GL30C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING);
            boolean bypass = ImmediateState.bypass;
            boolean redirectFramebuffer = ImmediateState.safeToMultiply;
            // Iris normally sends native shaders to the main target, which its final pass replaces.
            ImmediateState.bypass = true;
            ImmediateState.safeToMultiply = false;
            try {
                pipeline.bindDefault();
                var frame = ClientTemporalFrame.current();
                if (frame.active()) {
                    var temporal = GuidanceTemporalUniform.current();
                    BoundaryRenderer.renderTemporal(pass, temporal, false);
                    NavigationSurfaceRenderer.renderTemporal(pass, temporal, false);

                    ((IrisTemporalTargets) pipeline).veiled$guidanceMask().bindAsDrawBuffer();
                    BoundaryRenderer.renderTemporal(pass, temporal, true);
                    NavigationSurfaceRenderer.renderTemporal(pass, temporal, true);
                } else {
                    draw(pass);
                }
            } finally {
                try {
                    if (previousPipeline != null) pass.setPipeline(previousPipeline);
                } finally {
                    GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, previousDraw);
                    GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, previousRead);
                    ImmediateState.safeToMultiply = redirectFramebuffer;
                    ImmediateState.bypass = bypass;
                }
            }
            return true;
        }
    }
}
