package net.methanium.veiled.map;

public record MapSaveTransaction(String mapId, String templateId, long targetRevision,
        MapDefinition targetDefinition, Stage stage) {
    public enum Stage { PREPARED, TEMPLATE_PUBLISHED }

    public MapSaveTransaction withStage(Stage value) {
        return new MapSaveTransaction(mapId, templateId, targetRevision, targetDefinition, value);
    }
}
