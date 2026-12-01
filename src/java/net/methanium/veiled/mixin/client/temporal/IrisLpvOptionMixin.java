package net.methanium.veiled.mixin.client.temporal;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;
import net.irisshaders.iris.features.FeatureFlags;
import net.irisshaders.iris.shaderpack.include.IncludeGraph;
import net.irisshaders.iris.shaderpack.option.ShaderPackOptions;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.RendererOptionPolicy;
import net.methanium.veiled.client.atmosphere.VeiledPackIdentity;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL43C;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.shaderpack.ShaderPack", remap = false)
abstract class IrisLpvOptionMixin {
    @ModifyArgs(method = "<init>(Ljava/nio/file/Path;Ljava/util/Map;Lcom/google/common/collect/ImmutableList;Z)V",
        at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/shaderpack/option/ShaderPackOptions;<init>(Lnet/irisshaders/iris/shaderpack/include/IncludeGraph;Ljava/util/Map;)V"))
    private static void veiled$resolveOptions(Args arguments) {
        IncludeGraph graph = arguments.get(0);
        var identity = VeiledPackIdentity.inspect(graph);
        if (identity == VeiledPackIdentity.OTHER) return;

        Map<String, String> overrides = arguments.get(1);
        var parsed = new ShaderPackOptions(graph, overrides);
        Map<String, Boolean> requested = new HashMap<>();
        parsed.getOptionSet().getBooleanOptions().keySet().forEach(name ->
            requested.put(name, parsed.getOptionValues().getBooleanValueOrDefault(name)));

        boolean supportedAdapter = FabricLoader.getInstance().getModContainer("iris")
            .map(mod -> mod.getMetadata().getVersion().getFriendlyString().equals("1.11.7+mc26.3"))
            .orElse(false);
        String bridgeFailure = switch (identity) {
            case HOST -> supportedAdapter ? null : "unsupported Iris bridge version";
            case STANDALONE -> "standalone shader build";
            default -> "unsupported Veiled shader ABI";
        };
        String lpvFailure = bridgeFailure == null && Boolean.TRUE.equals(requested.get("VEILED_LPV"))
            ? veiled$lpvFailure(parsed) : null;
        boolean blending = bridgeFailure == null
            && FeatureFlags.PER_BUFFER_BLENDING.isUsable();
        String directFailure = bridgeFailure == null && lpvFailure == null && Boolean.TRUE.equals(requested.get("VEILED_LPV"))
                && Boolean.TRUE.equals(requested.get("VEILED_DIRECT_BLOCK_LIGHTS"))
            ? veiled$directFailure(parsed) : null;
        boolean actorsRequested = Boolean.TRUE.equals(requested.get("VEILED_ACTOR_SHADOWS"))
            || Boolean.TRUE.equals(requested.get("VEILED_REFLECTIONS"));
        String actorFailure = bridgeFailure == null && actorsRequested ? veiled$actorFailure() : null;
        String reflectionFailure = bridgeFailure == null && Boolean.TRUE.equals(requested.get("VEILED_REFLECTIONS"))
                && "0".equals(parsed.getOptionValues().getStringValueOrDefault("REFLECTION_DEPTH"))
            ? "reflection depth is zero" : actorFailure;
        String coloredCelestialFailure = bridgeFailure == null && Boolean.TRUE.equals(requested.get("VEILED_COLORED_CELESTIAL_SHADOWS"))
            ? veiled$coloredCelestialFailure(requested) : null;

        var decision = RendererOptionPolicy.resolve(requested, bridgeFailure, lpvFailure, blending, directFailure,
            actorFailure, reflectionFailure, coloredCelestialFailure);
        LogUtils.getLogger().info("Veiled shader pack {}: requested {}, effective {}, disabled {}", identity,
            veiled$enabledOptions(decision.requested()), veiled$enabledOptions(decision.effective()), decision.disabled());
        if (!decision.disabled().isEmpty()) arguments.set(1, decision.apply(overrides));
    }

    @Unique
    private static java.util.List<String> veiled$enabledOptions(Map<String, Boolean> options) {
        return options.entrySet().stream().filter(Map.Entry::getValue).map(Map.Entry::getKey).sorted().toList();
    }

    @Unique
    private static String veiled$lpvFailure(ShaderPackOptions parsed) {
        if (!GL.getCapabilities().OpenGL43 || !FeatureFlags.CUSTOM_IMAGES.isUsable()
                || !FeatureFlags.COMPUTE_SHADERS.isUsable()) {
            return "Iris compute shaders or custom images unavailable";
        }
        if (!parsed.getOptionSet().getStringOptions().containsKey("LPV_SIZE")) return "missing LPV_SIZE";
        String size = parsed.getOptionValues().getStringValueOrDefault("LPV_SIZE");
        var grid = RendererContract.LPV_SIZES.stream().filter(value -> value.toString().equals(size)).findFirst();
        if (grid.isEmpty()) return "invalid LPV_SIZE " + size;

        if (GL43C.glGetInteger(GL43C.GL_MAX_VERTEX_IMAGE_UNIFORMS) < 2
                || GL43C.glGetInteger(GL43C.GL_MAX_COMPUTE_IMAGE_UNIFORMS) < 6
                || GL43C.glGetInteger(GL43C.GL_MAX_IMAGE_UNITS) < 6
                || GL43C.glGetInteger(GL43C.GL_MAX_COMBINED_IMAGE_UNIFORMS) < 6
                || GL43C.glGetInteger(GL43C.GL_MAX_TEXTURE_IMAGE_UNITS) < 16
                || GL43C.glGetInteger(GL43C.GL_MAX_3D_TEXTURE_SIZE) < grid.get()) {
            return "insufficient OpenGL limits for LPV_SIZE " + size;
        }

        return null;
    }

    @Unique
    private static String veiled$actorFailure() {
        int meshHeight = 1 + RendererContract.SCENE_ACTOR_BOUNDS + RendererContract.SCENE_ACTOR_TRIANGLES;
        int maximum = GL43C.glGetInteger(GL43C.GL_MAX_TEXTURE_SIZE);
        return maximum < Math.max(meshHeight, RendererContract.SCENE_ACTOR_ATLAS_SIZE)
            ? "insufficient OpenGL texture size for the actor scene" : null;
    }

    @Unique
    private static String veiled$coloredCelestialFailure(Map<String, Boolean> requested) {
        if (!Boolean.TRUE.equals(requested.get("DIRECTIONAL_LIGHTING"))
                || !Boolean.TRUE.equals(requested.get("VEILED_CELESTIAL_SHADOWS"))) {
            return "colored transmission requires celestial shadows";
        }
        if (!GL.getCapabilities().OpenGL42 || !FeatureFlags.CUSTOM_IMAGES.isUsable()
                || GL43C.glGetInteger(GL43C.GL_MAX_FRAGMENT_IMAGE_UNIFORMS) < 1
                || GL43C.glGetInteger(GL43C.GL_MAX_3D_TEXTURE_SIZE) < RendererContract.CELESTIAL_SHADOW_RESOLUTION) {
            return "insufficient OpenGL image support for colored celestial shadows";
        }
        return null;
    }

    @Unique
    private static String veiled$directFailure(ShaderPackOptions parsed) {
        if (!GL.getCapabilities().OpenGL45) return "optical texture upload requires OpenGL 4.5";
        int size = Integer.parseInt(parsed.getOptionValues().getStringValueOrDefault("LPV_SIZE"));
        if (GL43C.glGetInteger(GL43C.GL_MAX_3D_TEXTURE_SIZE) < size + RendererContract.SCENE_TILE_SIZE
                || GL43C.glGetInteger(GL43C.GL_MAX_TEXTURE_IMAGE_UNITS) < 24
                || GL43C.glGetInteger(GL43C.GL_MAX_COMPUTE_TEXTURE_IMAGE_UNITS) < 16
                || GL43C.glGetInteger(GL43C.GL_MAX_COMPUTE_IMAGE_UNIFORMS) < 7
                || GL43C.glGetInteger(GL43C.GL_MAX_COMBINED_IMAGE_UNIFORMS) < 8
                || GL43C.glGetInteger(GL43C.GL_MAX_IMAGE_UNITS) < 8) {
            return "insufficient OpenGL limits for direct lighting";
        }
        return null;
    }
}
