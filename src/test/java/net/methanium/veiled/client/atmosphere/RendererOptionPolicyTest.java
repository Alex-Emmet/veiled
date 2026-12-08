package net.methanium.veiled.client.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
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
    void secondaryResourceFailureLeavesDirectLightingAndItsConsumersEnabled() {
        var requested = Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true,
            "VEILED_SECONDARY_LIGHTS", true, "VEILED_ACTOR_SHADOWS", true, "VEILED_REFLECTIONS", true);
        var decision = RendererOptionPolicy.resolve(requested, FULL, Map.of("VEILED_SECONDARY_LIGHTS", "seed extent"));
        assertEquals(Map.of("VEILED_SECONDARY_LIGHTS", "seed extent"), decision.disabled());
        assertTrue(decision.effective().get("VEILED_DIRECT_BLOCK_LIGHTS"));
        assertTrue(decision.effective().get("VEILED_ACTOR_SHADOWS"));
        assertTrue(decision.effective().get("VEILED_REFLECTIONS"));

        var noDirect = RendererOptionPolicy.resolve(requested, FULL, Map.of("VEILED_DIRECT_BLOCK_LIGHTS", "terrain upload"));
        assertEquals("terrain upload", noDirect.disabled().get("VEILED_SECONDARY_LIGHTS"));

        var disabled = RendererOptionPolicy.resolve(Map.of("VEILED_SECONDARY_LIGHTS", false), FULL, Map.of());
        assertTrue(disabled.disabled().isEmpty());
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
    void opaqueDirectHistoryRequiresTargetsAndCanShareComposition() {
        var requested = Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true,
            "VEILED_TAA", true, "VEILED_DIRECT_LIGHT_HISTORY", true);
        assertEquals(requested, RendererOptionPolicy.resolve(requested, FULL, Map.of()).effective());

        var noTargets = RendererOptionPolicy.resolve(requested, FULL,
            Map.of("VEILED_DIRECT_LIGHT_HISTORY", "insufficient simultaneous outputs"));
        assertEquals(Map.of("VEILED_DIRECT_LIGHT_HISTORY", "insufficient simultaneous outputs"), noTargets.disabled());
        assertTrue(noTargets.effective().get("VEILED_DIRECT_BLOCK_LIGHTS"));

        for (String companion : new String[] {"VEILED_SECONDARY_LIGHTS", "VEILED_WIDE_LOCAL_LIGHTS", "VEILED_REFLECTIONS"}) {
            var combined = new HashMap<>(requested);
            combined.put(companion, true);
            var decision = RendererOptionPolicy.resolve(combined, FULL, Map.of());
            assertTrue(decision.disabled().isEmpty());
            assertEquals(combined, decision.effective());
        }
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

    @Test
    void generatedResourceRulesMatchTheBuildEvaluator() throws Exception {
        var resource = getClass().getResourceAsStream("/veiled-renderer/resource-cases.json");
        assertNotNull(resource, "generated resource cases");
        int cases = 0;
        try (var reader = new InputStreamReader(resource, StandardCharsets.UTF_8)) {
            for (var element : JsonParser.parseReader(reader).getAsJsonArray()) {
                var testCase = element.getAsJsonObject();
                Map<String, Integer> macros = new HashMap<>();
                testCase.getAsJsonObject("macros").entrySet().forEach(entry -> macros.put(entry.getKey(), entry.getValue().getAsInt()));
                Map<String, Integer> expected = new TreeMap<>();
                testCase.getAsJsonObject("requirements").entrySet()
                    .forEach(entry -> expected.put(entry.getKey(), entry.getValue().getAsInt()));
                assertEquals(expected, new TreeMap<>(RendererResourceRequirements.evaluate(macros)),
                    testCase.get("name").getAsString());
                cases++;
            }
        }
        assertTrue(cases > 0);
    }

    @Test
    void additiveResourceRulesKeepTheirContractValues() {
        var materials = required(Map.of("VEILED_DIRECT_MATERIALS", true));
        assertEquals(17, materials.get("fragmentSamplers"));
        assertEquals(17, materials.get("combinedSamplers"));

        var direct = Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true);
        var directMaterials = required(with(direct, "VEILED_DIRECT_MATERIALS"));
        assertEquals(25, directMaterials.get("fragmentSamplers"));
        assertEquals(32, directMaterials.get("combinedSamplers"));

        var colored = required(with(direct, "DIRECTIONAL_LIGHTING", "VEILED_CELESTIAL_SHADOWS", "VEILED_COLORED_CELESTIAL_SHADOWS"));
        assertEquals(26, colored.get("fragmentSamplers"));
        assertEquals(33, colored.get("combinedSamplers"));
        assertEquals(4, colored.get("fragmentImages"));
        assertEquals(8, colored.get("combinedImages"));

        var fogVolume = Map.of("VEILED_FOG", true, "VEILED_LAYERED_ATMOSPHERE", true, "VEILED_FOG_VOLUME", true);
        var fogOnly = required(fogVolume);
        assertEquals(16, fogOnly.get("fragmentSamplers"));
        assertEquals(16, fogOnly.get("computeSamplers"));
        assertEquals(2, fogOnly.get("computeImages"));
        assertEquals(2, fogOnly.get("combinedImages"));
        var fogDirect = new HashMap<>(fogVolume);
        fogDirect.putAll(direct);
        assertEquals(27, required(fogDirect).get("fragmentSamplers"));
        assertEquals(34, required(fogDirect).get("combinedSamplers"));

        var wide = required(with(direct, "VEILED_WIDE_LOCAL_LIGHTS"));
        assertEquals(26, wide.get("fragmentSamplers"));
        assertEquals(33, wide.get("combinedSamplers"));

        var water = required(with(direct, "VEILED_REFLECTIONS", "VEILED_LAYERED_ATMOSPHERE", "VEILED_WATER_REFRACTION"));
        assertEquals(26, water.get("fragmentSamplers"));
        assertEquals(33, water.get("combinedSamplers"));
    }

    @Test
    void coloredCelestialCannotExceedTheCollectedSamplerLimit() {
        var requested = with(Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true),
            "DIRECTIONAL_LIGHTING", "VEILED_CELESTIAL_SHADOWS", "VEILED_COLORED_CELESTIAL_SHADOWS");
        var exact = required(requested);
        var fits = RendererOptionPolicy.resolve(requested, FULL, Map.of(), exact);
        assertTrue(fits.disabled().isEmpty());
        assertNull(RendererOptionPolicy.resourceFailure(fits, FULL, exact));

        var below = new HashMap<>(exact);
        below.put("fragmentSamplers", exact.get("fragmentSamplers") - 1);
        var decision = RendererOptionPolicy.resolve(requested, FULL, Map.of(), below);
        assertEquals(Map.of("VEILED_COLORED_CELESTIAL_SHADOWS", "OpenGL fragmentSamplers: 25 available, 26 required"),
            decision.disabled());
        assertTrue(decision.effective().get("VEILED_DIRECT_BLOCK_LIGHTS"));
        assertNull(RendererOptionPolicy.resourceFailure(decision, FULL, below));
    }

    @Test
    void conflictingAlternativesYieldBeforeDirectLightingAtTheSamplerLimit() {
        var requested = with(Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true),
            "DIRECTIONAL_LIGHTING", "VEILED_CELESTIAL_SHADOWS", "VEILED_COLORED_CELESTIAL_SHADOWS",
            "VEILED_REFLECTIONS", "VEILED_LAYERED_ATMOSPHERE", "VEILED_WATER_REFRACTION");
        var limits = new HashMap<>(required(requested));
        limits.put("fragmentSamplers", 25);

        var decision = RendererOptionPolicy.resolve(requested, FULL, Map.of(), limits);
        assertTrue(decision.effective().get("VEILED_DIRECT_BLOCK_LIGHTS"));
        assertTrue(decision.effective().get("VEILED_REFLECTIONS"));
        assertFalse(decision.effective().get("VEILED_COLORED_CELESTIAL_SHADOWS"));
        assertFalse(decision.effective().get("VEILED_WATER_REFRACTION"));
        assertNull(RendererOptionPolicy.resourceFailure(decision, FULL, limits));
    }

    @Test
    void resourceFallbackReducesTheFailedLimitAndPropagatesDependents() {
        var requested = Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true, "VEILED_DIRECT_MATERIALS", true,
            "VEILED_ACTOR_SHADOWS", true, "VEILED_REFLECTIONS", true);
        var limits = new HashMap<>(required(requested));
        limits.put("fragmentSamplers", 24);
        var decision = RendererOptionPolicy.resolve(requested, FULL, Map.of(), limits);
        String reason = "OpenGL fragmentSamplers: 24 available, 25 required";
        assertEquals(Map.of("VEILED_DIRECT_BLOCK_LIGHTS", reason, "VEILED_ACTOR_SHADOWS", reason, "VEILED_REFLECTIONS", reason),
            decision.disabled());
        assertTrue(decision.effective().get("VEILED_DIRECT_MATERIALS"));
        assertTrue(decision.effective().get("VEILED_LPV"));
        assertEquals(requested, decision.requested());
        assertEquals(17, required(decision.effective()).get("fragmentSamplers"));
    }

    @Test
    void unsatisfiableBaselineTerminatesAndReportsTheLimit() {
        var requested = Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true);
        var limits = new HashMap<>(required(requested));
        limits.put("vertexSamplers", 15);
        var decision = RendererOptionPolicy.resolve(requested, FULL, Map.of(), limits);
        assertEquals("OpenGL vertexSamplers: 15 available, 16 required", RendererOptionPolicy.resourceFailure(decision, FULL, limits));
        assertTrue(decision.disabled().isEmpty());
        assertEquals(requested, decision.requested());
    }

    private static Map<String, Boolean> with(Map<String, Boolean> base, String... enabled) {
        var options = new HashMap<>(base);
        for (String option : enabled) options.put(option, true);
        return options;
    }

    private static Map<String, Integer> required(Map<String, Boolean> options) {
        var macros = new HashMap<>(FULL);
        options.forEach((name, value) -> {
            if (value) macros.put(name, 1);
        });
        return RendererResourceRequirements.evaluate(macros);
    }
}
