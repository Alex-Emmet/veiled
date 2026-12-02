package net.methanium.veiled.client.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class RendererOptionPolicyTest {
    @Test
    void directLightingRequiresTheOpticalBridgeAndWorkingLpv() {
        var requested = Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true);
        var incompatible = RendererOptionPolicy.resolve(requested, null, null, true, "no optical upload");
        assertEquals(Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", false), incompatible.effective());
        assertEquals(requested, RendererOptionPolicy.resolve(requested, null, null, true, null).effective());
        assertFalse(RendererOptionPolicy.resolve(requested, null, "no LPV", true, null)
            .effective().get("VEILED_DIRECT_BLOCK_LIGHTS"));
    }

    @Test
    void actorShadowsAndReflectionsHaveIndependentCapabilityFailures() {
        var requested = Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true,
            "VEILED_ACTOR_SHADOWS", true, "VEILED_REFLECTIONS", true);
        var noActorShadows = RendererOptionPolicy.resolve(requested, null, null, true, null,
            "actor shadow limit", null, null);
        assertFalse(noActorShadows.effective().get("VEILED_ACTOR_SHADOWS"));
        assertTrue(noActorShadows.effective().get("VEILED_REFLECTIONS"));

        var noReflections = RendererOptionPolicy.resolve(requested, null, null, true, null,
            null, "reflection depth is zero", null);
        assertTrue(noReflections.effective().get("VEILED_ACTOR_SHADOWS"));
        assertFalse(noReflections.effective().get("VEILED_REFLECTIONS"));

        var noTerrain = RendererOptionPolicy.resolve(requested, null, null, true, "no optical upload");
        assertEquals(Map.of("VEILED_DIRECT_BLOCK_LIGHTS", "no optical upload",
            "VEILED_ACTOR_SHADOWS", "no optical upload", "VEILED_REFLECTIONS", "no optical upload"), noTerrain.disabled());
    }

    @Test
    void reconstructionRequiresEffectiveReflectionAndTaaAndKeepsUnfilteredReflectionOnOutputFailure() {
        var requested = Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true,
            "VEILED_REFLECTIONS", true, "VEILED_TAA", true, "VEILED_REFLECTION_DENOISE", true);
        assertEquals(requested, RendererOptionPolicy.resolve(requested, null, null, true, null).effective());

        var noOutputs = RendererOptionPolicy.resolve(requested, null, null, true, null,
            null, null, null, "insufficient simultaneous outputs", null, null);
        assertEquals(Map.of("VEILED_REFLECTION_DENOISE", "insufficient simultaneous outputs"), noOutputs.disabled());
        assertTrue(noOutputs.effective().get("VEILED_REFLECTIONS"));
        assertTrue(noOutputs.effective().get("VEILED_TAA"));

        var noTaa = RendererOptionPolicy.resolve(requested, null, null, false, null);
        assertFalse(noTaa.effective().get("VEILED_REFLECTION_DENOISE"));
        assertTrue(noTaa.effective().get("VEILED_REFLECTIONS"));

        var noReflections = RendererOptionPolicy.resolve(requested, null, null, true, null,
            null, "reflection depth is zero", null);
        assertFalse(noReflections.effective().get("VEILED_REFLECTION_DENOISE"));
        assertTrue(noReflections.effective().get("VEILED_TAA"));
    }

    @Test
    void imageAndBlendingFallbacksKeepTheOtherFeature() {
        var requested = Map.of("VEILED_LPV", true, "VEILED_TAA", true);
        var noImages = RendererOptionPolicy.resolve(requested, null, "no images", true);
        assertEquals(Map.of("VEILED_LPV", false, "VEILED_TAA", true), noImages.effective());

        var noBlending = RendererOptionPolicy.resolve(requested, null, null, false);
        assertEquals(Map.of("VEILED_LPV", true, "VEILED_TAA", false), noBlending.effective());
        assertEquals(requested, noBlending.requested());
    }

    @Test
    void layeredAtmosphereCanRunWithoutTaaWhenBlendingIsAvailable() {
        var requested = Map.of("VEILED_LAYERED_ATMOSPHERE", true, "VEILED_TAA", false);
        assertEquals(requested, RendererOptionPolicy.resolve(requested, null, null, true).effective());
        assertFalse(RendererOptionPolicy.resolve(requested, null, null, false)
            .effective().get("VEILED_LAYERED_ATMOSPHERE"));
    }

    @Test
    void primaryWaterRefractionFallsBackWhenEitherProducerIsUnavailable() {
        var requested = Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true,
            "VEILED_REFLECTIONS", true, "VEILED_LAYERED_ATMOSPHERE", true, "VEILED_WATER_REFRACTION", true);
        assertEquals(requested, RendererOptionPolicy.resolve(requested, null, null, true, null).effective());

        var noSnapshot = RendererOptionPolicy.resolve(requested, null, null, true, null,
            null, null, null, null, null, "insufficient fragment samplers");
        assertEquals(Map.of("VEILED_WATER_REFRACTION", "insufficient fragment samplers"), noSnapshot.disabled());
        assertTrue(noSnapshot.effective().get("VEILED_REFLECTIONS"));

        var noLayeredAtmosphere = RendererOptionPolicy.resolve(requested, null, null, false, null);
        assertFalse(noLayeredAtmosphere.effective().get("VEILED_WATER_REFRACTION"));
        assertTrue(noLayeredAtmosphere.effective().get("VEILED_REFLECTIONS"));
    }

    @Test
    void unsupportedHostOnlyDisablesRequestedHostOptions() {
        var requested = Map.of("VEILED_LPV", true, "VEILED_DIRECT_BLOCK_LIGHTS", true,
            "VEILED_LAYERED_ATMOSPHERE", true, "VEILED_TAA", false, "VEILED_FILTERED_BLOOM", true);
        var unsupported = RendererOptionPolicy.resolve(requested, "unsupported ABI", null, true);
        assertEquals(Map.of("VEILED_LPV", "false", "VEILED_DIRECT_BLOCK_LIGHTS", "false",
            "VEILED_LAYERED_ATMOSPHERE", "false", "LPV_SIZE", "48"), unsupported.apply(Map.of("LPV_SIZE", "48")));
        assertTrue(unsupported.effective().get("VEILED_FILTERED_BLOOM"));
        assertFalse(unsupported.effective().get("VEILED_TAA"));
    }
}
