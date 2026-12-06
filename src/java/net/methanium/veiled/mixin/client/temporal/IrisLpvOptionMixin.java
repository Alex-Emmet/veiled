package net.methanium.veiled.mixin.client.temporal;

import com.google.common.collect.ImmutableList;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.logging.LogUtils;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import net.irisshaders.iris.features.FeatureFlags;
import net.irisshaders.iris.helpers.StringPair;
import net.irisshaders.iris.shaderpack.include.IncludeGraph;
import net.irisshaders.iris.shaderpack.option.ShaderPackOptions;
import net.irisshaders.iris.shaderpack.option.values.OptionValues;
import net.methanium.veiled.client.atmosphere.IrisShaderOptionsAccess;
import net.methanium.veiled.client.atmosphere.OpenGlResourceLimit;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.RendererOptionPolicy;
import net.methanium.veiled.client.atmosphere.RendererPreferencesStore;
import net.methanium.veiled.client.atmosphere.RendererResourceRequirements;
import net.methanium.veiled.client.atmosphere.VeiledPackIdentity;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL43C;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.shaderpack.ShaderPack", remap = false)
abstract class IrisLpvOptionMixin implements IrisShaderOptionsAccess {
    @Unique private boolean veiled$hostSettings;
    @Unique private ShaderPackOptions veiled$requestedOptions;
    @Unique private Map<String, String> veiled$optionFailures = Map.of();

    @ModifyArgs(method = "<init>(Ljava/nio/file/Path;Ljava/util/Map;Lcom/google/common/collect/ImmutableList;Z)V",
        at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/shaderpack/option/ShaderPackOptions;<init>(Lnet/irisshaders/iris/shaderpack/include/IncludeGraph;Ljava/util/Map;)V"))
    private void veiled$resolveOptions(Args arguments, Path root, Map<String, String> savedOptions,
            ImmutableList<StringPair> environmentDefines, boolean rewind) {
        IncludeGraph graph = arguments.get(0);
        var identity = VeiledPackIdentity.inspect(graph);
        if (identity == VeiledPackIdentity.OTHER) return;
        if (identity == VeiledPackIdentity.UNSUPPORTED) {
            throw new IllegalArgumentException("The selected Veiled shaderpack is incompatible with renderer ABI "
                + RendererContract.ABI);
        }

        veiled$hostSettings = identity == VeiledPackIdentity.HOST;
        if (veiled$hostSettings) RendererPreferencesStore.observeLegacy(savedOptions);

        var parsed = new ShaderPackOptions(graph, savedOptions);
        var requestedValues = parsed.getOptionValues();
        Map<String, Boolean> requested = new HashMap<>();
        var stringOptions = new TreeMap<String, String>();
        for (String name : RendererContract.MENU_OPTIONS) {
            if (parsed.getOptionSet().getBooleanOptions().containsKey(name)) {
                requested.put(name, requestedValues.getBooleanValueOrDefault(name));
            } else if (parsed.getOptionSet().getStringOptions().containsKey(name)) {
                stringOptions.put(name, requestedValues.getStringValueOrDefault(name));
            }
        }
        if (parsed.getOptionSet().isBooleanOption("VEILED_LPV_REPLACE")) {
            requested.put("VEILED_LPV_REPLACE", requestedValues.getBooleanValueOrDefault("VEILED_LPV_REPLACE"));
        }

        String bridgeFailure = identity == VeiledPackIdentity.STANDALONE ? "standalone shader build" : null;
        var environment = new HashMap<String, Integer>();
        for (var define : environmentDefines) {
            if (define.key().equals("MC_GLSL_VERSION") || define.key().equals("MAX_COLOR_BUFFERS")) {
                environment.put(define.key(), Integer.parseInt(define.value()));
            }
        }
        for (var feature : new FeatureFlags[]{FeatureFlags.PER_BUFFER_BLENDING, FeatureFlags.COMPUTE_SHADERS,
                FeatureFlags.CUSTOM_IMAGES}) {
            if (feature.isUsable()) environment.put("IRIS_FEATURE_" + feature.name(), 1);
        }
        if (bridgeFailure == null) environment.put("VEILED_HOST_BUILD", 1);
        if (bridgeFailure == null && stringOptions.containsKey("REFLECTION_DEPTH")) {
            environment.put("REFLECTION_DEPTH", Integer.parseInt(stringOptions.get("REFLECTION_DEPTH")));
        }

        String lpvFailure = bridgeFailure == null && Boolean.TRUE.equals(requested.get("VEILED_LPV"))
            ? veiled$lpvFailure(parsed) : null;
        String directFailure = bridgeFailure == null && lpvFailure == null && Boolean.TRUE.equals(requested.get("VEILED_LPV"))
                && Boolean.TRUE.equals(requested.get("VEILED_DIRECT_BLOCK_LIGHTS"))
            ? veiled$directFailure(parsed) : null;
        String materialFailure = bridgeFailure == null && Boolean.TRUE.equals(requested.get("VEILED_DIRECT_MATERIALS"))
            ? veiled$directMaterialFailure() : null;
        boolean actorsRequested = Boolean.TRUE.equals(requested.get("VEILED_ACTOR_SHADOWS"))
            || Boolean.TRUE.equals(requested.get("VEILED_REFLECTIONS"));
        String actorFailure = bridgeFailure == null && actorsRequested ? veiled$actorFailure() : null;
        String coloredCelestialFailure = bridgeFailure == null && Boolean.TRUE.equals(requested.get("VEILED_COLORED_CELESTIAL_SHADOWS"))
            ? veiled$coloredCelestialFailure(
                Boolean.TRUE.equals(requested.get("VEILED_LPV")) && lpvFailure == null
                    ? Boolean.TRUE.equals(requested.get("VEILED_DIRECT_BLOCK_LIGHTS")) && directFailure == null
                        ? RendererResourceRequirements.DIRECT : RendererResourceRequirements.LPV
                    : RendererResourceRequirements.BASE)
            : null;

        String denoiseFailure = bridgeFailure == null && Boolean.TRUE.equals(requested.get("VEILED_REFLECTION_DENOISE"))
            ? veiled$firstLimitFailure(
                new OpenGlResourceLimit("draw buffers", GL43C.GL_MAX_DRAW_BUFFERS, 8),
                new OpenGlResourceLimit("color attachments", GL43C.GL_MAX_COLOR_ATTACHMENTS, 8))
            : null;

        boolean coloredCelestial = coloredCelestialFailure == null
            && Boolean.TRUE.equals(requested.get("VEILED_COLORED_CELESTIAL_SHADOWS"))
            && Boolean.TRUE.equals(requested.get("VEILED_CELESTIAL_SHADOWS"))
            && Boolean.TRUE.equals(requested.get("DIRECTIONAL_LIGHTING"));
        String fogVolumeFailure = bridgeFailure == null && Boolean.TRUE.equals(requested.get("VEILED_FOG_VOLUME"))
            ? veiled$fogVolumeFailure(parsed, Boolean.TRUE.equals(requested.get("VEILED_LPV")) && lpvFailure == null
                && Boolean.TRUE.equals(requested.get("VEILED_DIRECT_BLOCK_LIGHTS")) && directFailure == null, coloredCelestial)
            : null;

        String waterRefractionFailure = bridgeFailure == null && Boolean.TRUE.equals(requested.get("VEILED_WATER_REFRACTION"))
            ? veiled$waterRefractionFailure(fogVolumeFailure == null && Boolean.TRUE.equals(requested.get("VEILED_FOG_VOLUME"))
                && Boolean.TRUE.equals(requested.get("VEILED_FOG")))
            : null;

        var failures = new HashMap<String, String>();
        veiled$addFailure(failures, "VEILED_HOST_BUILD", bridgeFailure);
        veiled$addFailure(failures, "VEILED_LPV", lpvFailure);
        veiled$addFailure(failures, "VEILED_DIRECT_BLOCK_LIGHTS", directFailure);
        veiled$addFailure(failures, "VEILED_ACTOR_SHADOWS", actorFailure);
        veiled$addFailure(failures, "VEILED_DIRECT_MATERIALS", materialFailure);
        veiled$addFailure(failures, "VEILED_REFLECTIONS", actorFailure);
        veiled$addFailure(failures, "VEILED_COLORED_CELESTIAL_SHADOWS", coloredCelestialFailure);
        veiled$addFailure(failures, "VEILED_REFLECTION_DENOISE", denoiseFailure);
        veiled$addFailure(failures, "VEILED_FOG_VOLUME", fogVolumeFailure);
        veiled$addFailure(failures, "VEILED_WATER_REFRACTION", waterRefractionFailure);
        var decision = RendererOptionPolicy.resolve(requested, environment, failures);
        veiled$optionFailures = decision.disabled();
        boolean diagnostics = RendererContract.DIAGNOSTIC_OPTIONS.stream()
            .anyMatch(name -> Boolean.TRUE.equals(requested.get(name)) || !"0".equals(stringOptions.getOrDefault(name, "0")));
        LogUtils.getLogger().info("Veiled shader pack {} ABI {} requested {} values {}, compile options {}, unavailable {}, diagnostics {}",
            identity, RendererContract.ABI, veiled$enabledOptions(decision.requested()), stringOptions,
            veiled$enabledOptions(decision.effective()), veiled$optionFailures, diagnostics);
        if (!veiled$optionFailures.isEmpty()) {
            veiled$requestedOptions = parsed;
            arguments.set(1, decision.apply(savedOptions));
        }
    }

    @ModifyExpressionValue(method = "<init>(Ljava/nio/file/Path;Ljava/util/Map;Lcom/google/common/collect/ImmutableList;Z)V",
        at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/shaderpack/option/ShaderPackOptions;getOptionValues()Lnet/irisshaders/iris/shaderpack/option/values/OptionValues;"))
    private OptionValues veiled$scanRequestedProfile(OptionValues effective) {
        return veiled$requestedOptions == null ? effective : veiled$requestedOptions.getOptionValues();
    }

    @ModifyArg(method = "<init>(Ljava/nio/file/Path;Ljava/util/Map;Lcom/google/common/collect/ImmutableList;Z)V",
        at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/shaderpack/option/menu/OptionMenuContainer;<init>(Lnet/irisshaders/iris/shaderpack/properties/ShaderProperties;Lnet/irisshaders/iris/shaderpack/option/ShaderPackOptions;Lnet/irisshaders/iris/shaderpack/option/ProfileSet;)V"),
        index = 1)
    private ShaderPackOptions veiled$requestedMenuOptions(ShaderPackOptions effective) {
        return veiled$requestedOptions == null ? effective : veiled$requestedOptions;
    }

    @Override
    public boolean veiled$hostSettings() {
        return veiled$hostSettings;
    }

    @Override
    public ShaderPackOptions veiled$requestedShaderOptions() {
        return veiled$requestedOptions;
    }

    @Override
    public Map<String, String> veiled$shaderOptionFailures() {
        return veiled$optionFailures;
    }

    @Unique
    private static void veiled$addFailure(Map<String, String> failures, String option, String reason) {
        if (reason != null) failures.put(option, reason);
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

        var resourceFailure = veiled$resourceFailure(RendererResourceRequirements.LPV);
        if (resourceFailure != null) return resourceFailure;
        if (GL43C.glGetInteger(GL43C.GL_MAX_3D_TEXTURE_SIZE) < grid.get()) {
            return "OpenGL 3D texture extent cannot allocate LPV_SIZE " + size;
        }

        return null;
    }

    @Unique
    private static String veiled$directMaterialFailure() {
        var limits = RendererResourceRequirements.BASE;
        int extra = RendererContract.DIRECT_MATERIAL_EXTRA_SAMPLERS;
        return veiled$firstLimitFailure(
            new OpenGlResourceLimit("fragment samplers", GL43C.GL_MAX_TEXTURE_IMAGE_UNITS, limits.fragmentSamplers() + extra),
            new OpenGlResourceLimit("combined samplers", GL43C.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS,
                limits.combinedSamplers() + extra));
    }

    @Unique
    private static String veiled$actorFailure() {
        int maximum = GL43C.glGetInteger(GL43C.GL_MAX_TEXTURE_SIZE);
        return maximum < RendererContract.SCENE_ACTOR_MESH_WIDTH || maximum < RendererContract.SCENE_ACTOR_MESH_HEIGHT
                || maximum < RendererContract.SCENE_ACTOR_ATLAS_SIZE
            ? "insufficient OpenGL texture size for the actor scene" : null;
    }

    @Unique
    private static String veiled$coloredCelestialFailure(RendererResourceRequirements base) {
        if (!GL.getCapabilities().OpenGL42 || !FeatureFlags.CUSTOM_IMAGES.isUsable()
                || GL43C.glGetInteger(GL43C.GL_MAX_3D_TEXTURE_SIZE) < RendererContract.CELESTIAL_SHADOW_RESOLUTION) {
            return "insufficient OpenGL image support for colored celestial shadows";
        }
        var extra = RendererResourceRequirements.COLORED_CELESTIAL;
        return veiled$firstLimitFailure(
            new OpenGlResourceLimit("fragment images", GL43C.GL_MAX_FRAGMENT_IMAGE_UNIFORMS,
                base.fragmentImages() + extra.fragmentImages()),
            new OpenGlResourceLimit("combined images", GL43C.GL_MAX_COMBINED_IMAGE_UNIFORMS,
                Math.max(base.combinedImages(), extra.combinedImages())));
    }

    @Unique
    private static String veiled$directFailure(ShaderPackOptions parsed) {
        if (!GL.getCapabilities().OpenGL45) return "optical texture upload requires OpenGL 4.5";
        int size = Integer.parseInt(parsed.getOptionValues().getStringValueOrDefault("LPV_SIZE"));
        if (GL43C.glGetInteger(GL43C.GL_MAX_3D_TEXTURE_SIZE) < size + RendererContract.SCENE_TILE_SIZE) {
            return "OpenGL 3D texture extent cannot allocate the optical scene for LPV_SIZE " + size;
        }
        return veiled$resourceFailure(RendererResourceRequirements.DIRECT);
    }

    @Unique
    private static String veiled$fogVolumeFailure(ShaderPackOptions options, boolean direct, boolean coloredCelestial) {
        if (!GL.getCapabilities().OpenGL43 || !FeatureFlags.COMPUTE_SHADERS.isUsable()) {
            return "fog volume requires Iris compute shaders";
        }

        int width = "1".equals(options.getOptionValues().getStringValueOrDefault("FOG_VOLUME_LAYOUT"))
            ? RendererContract.FOG_VOLUME_WIDTH_1 : RendererContract.FOG_VOLUME_WIDTH_0;
        var limits = RendererResourceRequirements.DIRECT;
        int extra = RendererContract.FOG_VOLUME_EXTRA_SAMPLERS;
        if (coloredCelestial) extra += RendererContract.COLORED_CELESTIAL_EXTRA_SAMPLERS;
        return veiled$firstLimitFailure(
            new OpenGlResourceLimit("2D texture extent", GL43C.GL_MAX_TEXTURE_SIZE, width),
            new OpenGlResourceLimit("fragment samplers", GL43C.GL_MAX_TEXTURE_IMAGE_UNITS,
                direct ? limits.fragmentSamplers() + extra : 0),
            new OpenGlResourceLimit("combined samplers", GL43C.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS,
                direct ? limits.combinedSamplers() + extra : 0),
            new OpenGlResourceLimit("compute images", GL43C.GL_MAX_COMPUTE_IMAGE_UNIFORMS, 2),
            new OpenGlResourceLimit("combined images", GL43C.GL_MAX_COMBINED_IMAGE_UNIFORMS, 2),
            new OpenGlResourceLimit("image units", GL43C.GL_MAX_IMAGE_UNITS, 2));
    }

    @Unique
    private static String veiled$waterRefractionFailure(boolean fogVolume) {
        var limits = RendererResourceRequirements.DIRECT;
        int extra = RendererContract.WATER_REFRACTION_EXTRA_SAMPLERS;
        if (fogVolume) extra += RendererContract.FOG_VOLUME_EXTRA_SAMPLERS;
        return veiled$firstLimitFailure(
            new OpenGlResourceLimit("fragment samplers", GL43C.GL_MAX_TEXTURE_IMAGE_UNITS, limits.fragmentSamplers() + extra),
            new OpenGlResourceLimit("combined samplers", GL43C.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS, limits.combinedSamplers() + extra));
    }

    @Unique
    private static String veiled$resourceFailure(RendererResourceRequirements limits) {
        return veiled$firstLimitFailure(
            new OpenGlResourceLimit("vertex samplers", GL43C.GL_MAX_VERTEX_TEXTURE_IMAGE_UNITS, limits.vertexSamplers()),
            new OpenGlResourceLimit("fragment samplers", GL43C.GL_MAX_TEXTURE_IMAGE_UNITS, limits.fragmentSamplers()),
            new OpenGlResourceLimit("compute samplers", GL43C.GL_MAX_COMPUTE_TEXTURE_IMAGE_UNITS, limits.computeSamplers()),
            new OpenGlResourceLimit("combined samplers", GL43C.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS, limits.combinedSamplers()),
            new OpenGlResourceLimit("vertex images", GL43C.GL_MAX_VERTEX_IMAGE_UNIFORMS, limits.vertexImages()),
            new OpenGlResourceLimit("fragment images", GL43C.GL_MAX_FRAGMENT_IMAGE_UNIFORMS, limits.fragmentImages()),
            new OpenGlResourceLimit("compute images", GL43C.GL_MAX_COMPUTE_IMAGE_UNIFORMS, limits.computeImages()),
            new OpenGlResourceLimit("combined images", GL43C.GL_MAX_COMBINED_IMAGE_UNIFORMS, limits.combinedImages()),
            new OpenGlResourceLimit("image units", GL43C.GL_MAX_IMAGE_UNITS, limits.combinedImages()),
            new OpenGlResourceLimit("draw buffers", GL43C.GL_MAX_DRAW_BUFFERS, limits.drawBuffers()));
    }

    @Unique
    private static String veiled$firstLimitFailure(OpenGlResourceLimit... limits) {
        for (var limit : limits) {
            if (limit.required() == 0) continue;

            int available = GL43C.glGetInteger(limit.token());
            if (available < limit.required()) {
                return "OpenGL " + limit.label() + ": " + available + " available, " + limit.required() + " required";
            }
        }
        return null;
    }
}
