package net.methanium.veiled.client.atmosphere.scene;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.FlameFeatureRenderer;
import net.minecraft.client.renderer.feature.LeashFeatureRenderer;
import net.minecraft.client.renderer.feature.MovingBlockFeatureRenderer;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

final class ActorEnvelopes {
    private final Vector3f lower = new Vector3f();
    private final Vector3f upper = new Vector3f();
    private ModelBlockRenderer movingBlocks;

    static ActorChangeJournal.Bounds worldBounds(EntityRenderState state, Vector3f minimum, Vector3f maximum) {
        if (!minimum.isFinite() || !maximum.isFinite()) return null;
        return new ActorChangeJournal.Bounds(
            Math.nextDown(state.x + minimum.x), Math.nextDown(state.y + minimum.y), Math.nextDown(state.z + minimum.z),
            Math.nextUp(state.x + maximum.x), Math.nextUp(state.y + maximum.y), Math.nextUp(state.z + maximum.z));
    }

    boolean flame(FlameFeatureRenderer.Submit flame, Vector3f minimum, Vector3f maximum) {
        var state = flame.entityRenderState();
        float scale = state.boundingBoxWidth * 1.4f;
        float height = state.boundingBoxHeight / scale;
        if (!(scale > 0) || !Float.isFinite(height) || height > 1024) return false;

        // FlameFeatureRenderer advances each billboard by 0.45 up and 0.03 forward.
        float layers = (float) Math.ceil(height / 0.45f) + 1;
        float depth = 0.3f - (int) height * 0.02f;
        var pose = new Matrix4f(flame.pose().pose()).scale(scale).rotate(flame.rotation());
        return box(pose, -0.5f, 0, depth + Math.min(0, -0.03f * layers),
            0.5f, layers * 0.45f + 1.4f, depth, minimum, maximum);
    }

    boolean leash(LeashFeatureRenderer.Submit leash, Vector3f minimum, Vector3f maximum) {
        var state = leash.leashState();
        var delta = state.end.subtract(state.start);
        float dx = (float) delta.x, dy = (float) delta.y, dz = (float) delta.z;
        if (!(dx * dx + dz * dz > 0)) return false;

        // Both straight and quadratic vertical paths stay between their endpoints.
        float ribbon = 0.05f;
        var pose = new Matrix4f(leash.pose()).translate((float) state.offset.x, (float) state.offset.y, (float) state.offset.z);
        return box(pose, Math.min(0, dx) - ribbon, Math.min(0, dy), Math.min(0, dz) - ribbon,
            Math.max(0, dx) + ribbon, Math.max(0, dy) + ribbon, Math.max(0, dz) + ribbon, minimum, maximum);
    }

    boolean movingBlock(Minecraft client, MovingBlockFeatureRenderer.Submit moving, Vector3f minimum, Vector3f maximum) {
        var state = moving.movingBlockRenderState();
        if (!state.blockState.getFluidState().isEmpty()) return false;
        if (movingBlocks == null) movingBlocks = new ModelBlockRenderer(false, false, client.getBlockColors());

        var model = client.getModelManager().getBlockStateModelSet().get(state.blockState);
        var point = new Vector3f();
        var finite = new boolean[] { true };
        movingBlocks.tesselateBlock((x, y, z, quad, instance) -> {
            for (int vertex = 0; vertex < 4; vertex++) {
                var position = quad.position(vertex);
                point.set(position.x() + x, position.y() + y, position.z() + z);
                moving.pose().transformPosition(point);
                if (point.isFinite()) {
                    minimum.min(point);
                    maximum.max(point);
                } else {
                    finite[0] = false;
                }
            }
        }, 0, 0, 0, state, state.blockPos, state.blockState, model, state.blockState.getSeed(state.randomSeedPos));
        return finite[0];
    }

    private boolean box(Matrix4fc pose, float minX, float minY, float minZ, float maxX, float maxY, float maxZ,
            Vector3f minimum, Vector3f maximum) {
        pose.transformAab(minX, minY, minZ, maxX, maxY, maxZ, lower, upper);
        if (!lower.isFinite() || !upper.isFinite()) return false;
        minimum.min(lower);
        maximum.max(upper);
        return true;
    }
}
