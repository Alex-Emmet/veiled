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
