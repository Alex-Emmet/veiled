package net.methanium.veiled.command;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

class CommandSuggestionsTest {
    @Test
    void roleCandidatesExcludeEnabledAndOutOfPresetValues() {
        assertEquals(List.of("monk", "spy"), CommandSuggestions.idsNotIn(
            List.of("monk", "ravenkeeper", "spy", "spy"), List.of("ravenkeeper")));
    }

    @Test
    void prefixMatchingIgnoresCase() {
        org.junit.jupiter.api.Assertions.assertTrue(CommandSuggestions.matches("RaV", "ravenkeeper"));
        org.junit.jupiter.api.Assertions.assertFalse(CommandSuggestions.matches("spy", "ravenkeeper"));
    }
}
