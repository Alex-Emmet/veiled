package net.methanium.veiled.map.validation;

import java.util.List;

public record StaticOpticalEvidence(String catalogueFingerprint, String structuralDigest, double emitterRange,
        int minY, int maxY, List<Section> sections, List<Emitter> emitters,
        List<MapOpticalPaletteValidator.PaletteEntry> inventory) {
    public static final int MAX_SECTIONS = 8192;
    public static final int MAX_EMITTERS = 32768;

    public record Section(int x, int y, int z, int coveredCells, boolean exteriorAir) {}

    public record Emitter(int x, int y, int z, String stateKey, MapOpticalPaletteValidator.Evidence evidence,
            Double emitterRange) {}

    public StaticOpticalEvidence {
        sections = List.copyOf(sections);
        emitters = List.copyOf(emitters);
        inventory = List.copyOf(inventory);
        if (!catalogueFingerprint.matches("[0-9a-f]{64}") || !structuralDigest.matches("[0-9a-f]{64}")
                || !Double.isFinite(emitterRange) || emitterRange <= 0.0 || minY > maxY
                || sections.isEmpty() || sections.size() > MAX_SECTIONS || emitters.size() > MAX_EMITTERS
                || inventory.stream().anyMatch(entry -> !entry.paths().keySet().equals(
                    java.util.EnumSet.allOf(MapOpticalPaletteValidator.Path.class)))) {
            throw new IllegalArgumentException("Invalid captured optical metadata");
        }
    }

    public static boolean catalogueMatches(StaticOpticalEvidence evidence) {
        return evidence != null && MapOpticalPaletteValidator.catalogueMatches(evidence.catalogueFingerprint(), evidence.emitterRange());
    }
}
