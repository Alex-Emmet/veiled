package net.methanium.veiled.client.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class RendererOptionPolicyTest {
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
