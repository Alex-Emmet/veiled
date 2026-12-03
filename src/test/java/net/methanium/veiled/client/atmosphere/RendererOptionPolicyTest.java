package net.methanium.veiled.client.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RendererOptionPolicyTest {
    private static final Map<String, Integer> FULL = Map.of(
        "VEILED_HOST_BUILD", 1, "MC_GLSL_VERSION", 460, "MAX_COLOR_BUFFERS", 32, "REFLECTION_DEPTH", 1,
        "IRIS_FEATURE_CUSTOM_IMAGES", 1, "IRIS_FEATURE_COMPUTE_SHADERS", 1, "IRIS_FEATURE_PER_BUFFER_BLENDING", 1);

    @Test
    void directMaterialsUseTheHostWithoutSceneOrHistoryCapabilities() {
        var requested = Map.of("VEILED_DIRECT_MATERIALS", true, "VEILED_REFLECTIONS", false);
        var host = Map.of("VEILED_HOST_BUILD", 1, "MC_GLSL_VERSION", 330, "REFLECTION_DEPTH", 0);
        assertEquals(requested, RendererOptionPolicy.resolve(requested, host, Map.of()).effective());

        var noHost = RendererOptionPolicy.resolve(requested, Map.of(), Map.of());
        assertEquals("requires the Veiled host bridge", noHost.disabled().get("VEILED_DIRECT_MATERIALS"));
        assertTrue(noHost.requested().get("VEILED_DIRECT_MATERIALS"));

        var noSampler = RendererOptionPolicy.resolve(requested, host,
            Map.of("VEILED_DIRECT_MATERIALS", "insufficient fragment samplers"));
        assertFalse(noSampler.effective().get("VEILED_DIRECT_MATERIALS"));
        assertEquals(requested, noSampler.requested());
        var custom = Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true, "VEILED_REFLECTIONS", true);
        var reflections = RendererOptionPolicy.resolve(custom, FULL, Map.of());
        assertEquals(custom, reflections.effective());
        assertFalse(reflections.requested().containsKey("VEILED_DIRECT_MATERIALS"));
    }

    @Test
    void failedTerrainUploadDisablesDependentFeaturesAndKeepsLpv() {
        var requested = Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true,
            "VEILED_ACTOR_SHADOWS", true, "VEILED_REFLECTIONS", true);
        var decision = RendererOptionPolicy.resolve(requested, FULL, Map.of("VEILED_DIRECT_BLOCK_LIGHTS", "no optical upload"));
        assertEquals(Map.of("VEILED_DIRECT_BLOCK_LIGHTS", "no optical upload", "VEILED_ACTOR_SHADOWS", "no optical upload",
            "VEILED_REFLECTIONS", "no optical upload"), decision.disabled());
        assertTrue(decision.effective().get("VEILED_LPV"));
        assertEquals(requested, decision.requested());
    }

    @Test
    void actorShadowsAndReflectionsHaveIndependentCapabilityFailures() {
        var requested = Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true,
            "VEILED_ACTOR_SHADOWS", true, "VEILED_REFLECTIONS", true);
        var noActorShadows = RendererOptionPolicy.resolve(requested, FULL, Map.of("VEILED_ACTOR_SHADOWS", "actor limit"));
        assertEquals(Map.of("VEILED_ACTOR_SHADOWS", "actor limit"), noActorShadows.disabled());
        assertTrue(noActorShadows.effective().get("VEILED_REFLECTIONS"));

        var noDepth = new HashMap<>(FULL);
        noDepth.put("REFLECTION_DEPTH", 0);
        var noReflections = RendererOptionPolicy.resolve(requested, noDepth, Map.of());
        assertEquals(Map.of("VEILED_REFLECTIONS", "reflection depth is zero"), noReflections.disabled());
        assertTrue(noReflections.effective().get("VEILED_ACTOR_SHADOWS"));
    }

    @Test
    void reconstructionRequiresNamedColorTargetsAndKeepsUnfilteredReflection() {
        var requested = Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true, "VEILED_REFLECTIONS", true,
            "VEILED_TAA", true, "VEILED_REFLECTION_DENOISE", true);
        assertEquals(requested, RendererOptionPolicy.resolve(requested, FULL, Map.of()).effective());

        var fewerTargets = new HashMap<>(FULL);
        fewerTargets.put("MAX_COLOR_BUFFERS", 25);
        var noHistory = RendererOptionPolicy.resolve(requested, fewerTargets, Map.of());
        assertEquals(Map.of("VEILED_REFLECTION_DENOISE", "Iris named color targets: 25 available, 32 required"), noHistory.disabled());
        assertTrue(noHistory.effective().get("VEILED_REFLECTIONS"));
        assertTrue(noHistory.effective().get("VEILED_TAA"));

        var noOutputs = RendererOptionPolicy.resolve(requested, FULL,
            Map.of("VEILED_REFLECTION_DENOISE", "insufficient simultaneous outputs"));
        assertEquals(Map.of("VEILED_REFLECTION_DENOISE", "insufficient simultaneous outputs"), noOutputs.disabled());
    }

    @Test
    void imageComputeAndBlendingFallbacksKeepIndependentFeatures() {
        var requested = Map.of("VEILED_LPV", true, "VEILED_TAA", true, "VEILED_LAYERED_ATMOSPHERE", true);
        var environment = new HashMap<>(FULL);
        environment.remove("IRIS_FEATURE_CUSTOM_IMAGES");
        var noImages = RendererOptionPolicy.resolve(requested, environment, Map.of());
        assertEquals(Map.of("VEILED_LPV", "Iris custom images unavailable"), noImages.disabled());

        environment.put("IRIS_FEATURE_CUSTOM_IMAGES", 1);
        environment.remove("IRIS_FEATURE_COMPUTE_SHADERS");
        var noCompute = RendererOptionPolicy.resolve(requested, environment, Map.of());
        assertEquals(Map.of("VEILED_LPV", "Iris compute shaders unavailable"), noCompute.disabled());

        environment.put("IRIS_FEATURE_COMPUTE_SHADERS", 1);
        environment.remove("IRIS_FEATURE_PER_BUFFER_BLENDING");
        var noBlending = RendererOptionPolicy.resolve(requested, environment, Map.of());
        assertEquals(Map.of("VEILED_LPV", true, "VEILED_TAA", false, "VEILED_LAYERED_ATMOSPHERE", false), noBlending.effective());
        assertEquals(requested, noBlending.requested());
    }

    @Test
    void primaryWaterRefractionFallsBackWhenEitherProducerIsUnavailable() {
        var requested = Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true,
            "VEILED_REFLECTIONS", true, "VEILED_LAYERED_ATMOSPHERE", true, "VEILED_WATER_REFRACTION", true);
        assertEquals(requested, RendererOptionPolicy.resolve(requested, FULL, Map.of()).effective());

        var noSnapshot = RendererOptionPolicy.resolve(requested, FULL,
            Map.of("VEILED_WATER_REFRACTION", "insufficient fragment samplers"));
        assertEquals(Map.of("VEILED_WATER_REFRACTION", "insufficient fragment samplers"), noSnapshot.disabled());
        assertTrue(noSnapshot.effective().get("VEILED_REFLECTIONS"));

        var noBlending = new HashMap<>(FULL);
        noBlending.remove("IRIS_FEATURE_PER_BUFFER_BLENDING");
        var noLayeredAtmosphere = RendererOptionPolicy.resolve(requested, noBlending, Map.of());
        assertFalse(noLayeredAtmosphere.effective().get("VEILED_WATER_REFRACTION"));
        assertTrue(noLayeredAtmosphere.effective().get("VEILED_REFLECTIONS"));
    }

    @Test
    void glareAppearanceAndNamedColorTargetsControlBloomIndependently() {
        var requested = Map.of("VEILED_FILTERED_BLOOM", true, "LIGHT_GLARE", false);
        assertEquals(Map.of("VEILED_FILTERED_BLOOM", "light glare is disabled"),
            RendererOptionPolicy.resolve(requested, FULL, Map.of()).disabled());

        var fewerTargets = new HashMap<>(FULL);
        fewerTargets.put("MAX_COLOR_BUFFERS", 18);
        var glare = Map.of("VEILED_FILTERED_BLOOM", true, "LIGHT_GLARE", true);
        var noBloom = RendererOptionPolicy.resolve(glare, fewerTargets, Map.of());
        assertEquals(Map.of("VEILED_FILTERED_BLOOM", "Iris named color targets: 18 available, 24 required"), noBloom.disabled());
        assertTrue(noBloom.effective().get("LIGHT_GLARE"));
    }

    @Test
    void unsupportedHostOnlyDisablesRequestedHostOptions() {
        var requested = Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true,
            "VEILED_LAYERED_ATMOSPHERE", true, "VEILED_TAA", false, "VEILED_FILTERED_BLOOM", true, "LIGHT_GLARE", true);
        var unsupported = RendererOptionPolicy.resolve(requested, Map.of("MAX_COLOR_BUFFERS", 32),
            Map.of("VEILED_HOST_BUILD", "unsupported Veiled shader ABI"));
        assertEquals(Map.of("VEILED_LPV", "unsupported Veiled shader ABI", "VEILED_DIRECT_BLOCK_LIGHTS", "unsupported Veiled shader ABI",
            "VEILED_LAYERED_ATMOSPHERE", "unsupported Veiled shader ABI"), unsupported.disabled());
        assertEquals(Map.of("VEILED_LPV", "false", "VEILED_DIRECT_BLOCK_LIGHTS", "false",
            "VEILED_LAYERED_ATMOSPHERE", "false", "LPV_SIZE", "48"), unsupported.apply(Map.of("LPV_SIZE", "48")));
        assertTrue(unsupported.effective().get("VEILED_FILTERED_BLOOM"));
    }
}
