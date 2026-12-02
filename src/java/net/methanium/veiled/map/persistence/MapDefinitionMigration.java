package net.methanium.veiled.map.persistence;

import net.methanium.veiled.map.model.MapDefinition;

public final class MapDefinitionMigration {
    private MapDefinitionMigration() {}

    public static boolean isLegacyWorldReference(MapDefinition map) {
        return map != null && (map.schemaVersion() != MapDefinition.CURRENT_SCHEMA
            || map.worldTemplateId() != null && map.worldTemplateId().contains(":"));
    }
}
