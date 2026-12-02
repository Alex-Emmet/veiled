package net.methanium.veiled.map.publication;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapStats;

import net.methanium.veiled.map.validation.ValidationReport;

public record MapCompatibilityReport(MapDefinition map, MapStats stats, ValidationReport validation) {
    public boolean compatible() { return validation.valid(); }
}
