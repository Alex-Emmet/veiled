package net.methanium.veiled.map.persistence;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.publication.PublicationRequirements;

public record MapSaveTransaction(String mapId, String templateId, long targetRevision,
        MapDefinition targetDefinition, SaveKind kind, Stage stage, boolean navigationRequired,
        PublicationRequirements requirements, String recoveryId) {
    public MapSaveTransaction(String mapId, String templateId, long targetRevision, MapDefinition targetDefinition,
            SaveKind kind, Stage stage, boolean navigationRequired, PublicationRequirements requirements) {
        this(mapId, templateId, targetRevision, targetDefinition, kind, stage, navigationRequired, requirements, null);
    }
    public MapSaveTransaction(String mapId, String templateId, long targetRevision, MapDefinition definition,
            SaveKind kind, Stage stage, boolean navigationRequired) {
        this(mapId, templateId, targetRevision, definition, kind, stage, navigationRequired, null);
    }
    public enum SaveKind { DRAFT, PUBLISHED }
    public enum Stage { PREPARED, TEMPLATE_PUBLISHED, ACOUSTICS_PUBLISHED, NAVIGATION_PUBLISHED }

    public MapSaveTransaction(String mapId, String templateId, long targetRevision,
            MapDefinition definition, SaveKind kind, Stage stage) {
        this(mapId, templateId, targetRevision, definition, kind, stage, false);
    }

    public MapSaveTransaction {
        // Transactions written before compiled acoustics existed contain no save kind.
        if (kind == null) kind = SaveKind.DRAFT;
        if (requirements == null) requirements = new PublicationRequirements(kind == SaveKind.PUBLISHED, navigationRequired, navigationRequired);
    }

    public MapSaveTransaction(String mapId, String templateId, long targetRevision, MapDefinition targetDefinition, Stage stage) {
        this(mapId, templateId, targetRevision, targetDefinition, SaveKind.DRAFT, stage);
    }

    public MapSaveTransaction withStage(Stage value) {
        return new MapSaveTransaction(mapId, templateId, targetRevision, targetDefinition, kind, value,
            navigationRequired, requirements, recoveryId);
    }

    public MapSaveTransaction withRecoveryId(String value) {
        return new MapSaveTransaction(mapId, templateId, targetRevision, targetDefinition, kind, stage,
            navigationRequired, requirements, value);
    }
}
