package net.methanium.veiled.client.atmosphere.scene;

import com.mojang.renderpearl.api.pipeline.BlendFunction;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.scene.ActorAtlas.Position;
import net.minecraft.client.renderer.rendertype.RenderType;

final class ActorSurface {
    static int flags(RenderType type, Position texture) {
        int flags = (type.pipeline().isCull() ? 1 : 0) | (type.hasBlending() ? 2 : 0)
            | (texture == null ? 4 : 0);
        var targets = type.pipeline().getColorTargetStates();
        var target = targets.isEmpty() ? null : targets.getFirst();
        if (target != null) {
            var blend = target.blendFunction().orElse(null);
            if (blend != null && !blend.color().equals(BlendFunction.TRANSLUCENT.color())
                    && !blend.color().equals(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA.color())) flags |= 8;
        }
        return flags;
    }

    static int material(Position texture, int itemMaterial, int emission) {
        int flags = (emission & 15) << 4;
        if (itemMaterial <= 0 || itemMaterial > RendererContract.SCENE_ID_MASK) return flags;
        if (texture != null && texture.controlSlot() >= 0) {
            flags |= (texture.controlSlot() + 1) << RendererContract.SCENE_ACTOR_CONTROL_SHIFT;
        }
        return flags | itemMaterial << RendererContract.SCENE_ACTOR_MATERIAL_SHIFT;
    }

    static float alphaThreshold(RenderType type) {
        return Float.parseFloat(type.pipeline().getShaderDefines().values().getOrDefault("ALPHA_CUTOUT", "0"));
    }

    private ActorSurface() {}
}
