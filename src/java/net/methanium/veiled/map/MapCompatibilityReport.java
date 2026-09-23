package net.methanium.veiled.map;

import net.methanium.veiled.map.validation.ValidationReport;

public record MapCompatibilityReport(MapDefinition map, MapStats stats, ValidationReport validation) {
    public boolean compatible() { return validation.valid(); }
}
