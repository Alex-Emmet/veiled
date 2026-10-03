package net.methanium.veiled.map;

public record MapSaveTransaction(String mapId, String templateId, long targetRevision,
        MapDefinition targetDefinition, SaveKind kind, Stage stage) {
    public enum SaveKind { DRAFT, PUBLISHED }
    public enum Stage { PREPARED, TEMPLATE_PUBLISHED, ACOUSTICS_PUBLISHED }

    public MapSaveTransaction {
        // Transactions written before compiled acoustics existed contain no save kind.
        if (kind == null) kind = SaveKind.DRAFT;
    }

    public MapSaveTransaction(String mapId, String templateId, long targetRevision, MapDefinition targetDefinition, Stage stage) {
        this(mapId, templateId, targetRevision, targetDefinition, SaveKind.DRAFT, stage);
    }

    public MapSaveTransaction withStage(Stage value) {
        return new MapSaveTransaction(mapId, templateId, targetRevision, targetDefinition, kind, value);
    }
}
