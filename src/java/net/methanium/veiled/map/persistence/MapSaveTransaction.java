package net.methanium.veiled.map.persistence;

import net.methanium.veiled.infrastructure.acoustic.storage.AcousticValidationReceipt;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.publication.PublicationRequirements;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

public record MapSaveTransaction(String mapId, String templateId, long targetRevision,
        MapDefinition targetDefinition, SaveKind kind, Stage stage, boolean navigationRequired,
        PublicationRequirements requirements, String recoveryId, UUID publicationId, AcousticValidationReceipt acousticReceipt) {
    public MapSaveTransaction(String mapId, String templateId, long targetRevision, MapDefinition targetDefinition,
            SaveKind kind, Stage stage, boolean navigationRequired, PublicationRequirements requirements) {
        this(mapId, templateId, targetRevision, targetDefinition, kind, stage, navigationRequired, requirements, null, null, null);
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
            navigationRequired, requirements, recoveryId, publicationId, acousticReceipt);
    }

    public MapSaveTransaction withRecoveryId(String value) {
        return new MapSaveTransaction(mapId, templateId, targetRevision, targetDefinition, kind, stage,
            navigationRequired, requirements, value, publicationId, acousticReceipt);
    }

    MapSaveTransaction withPublicationId(UUID id) {
        return new MapSaveTransaction(mapId, templateId, targetRevision, targetDefinition, kind, stage,
            navigationRequired, requirements, recoveryId, id, acousticReceipt);
    }

    MapSaveTransaction withAcousticReceipt(AcousticValidationReceipt receipt) {
        receipt.requireBinding(acousticBinding());
        return new MapSaveTransaction(mapId, templateId, targetRevision, targetDefinition, kind, stage,
            navigationRequired, requirements, recoveryId, publicationId, receipt);
    }

    AcousticValidationReceipt.Binding acousticBinding() {
        var json = MapJson.geometryV1().create();
        var inputs = new com.google.gson.JsonArray();
        inputs.add(mapId);
        inputs.add(templateId);
        inputs.add(targetDefinition.artifactRevision());
        inputs.add(targetDefinition.kind().name());
        inputs.add(json.toJsonTree(targetDefinition.playArea(), PlayArea.class));
        inputs.add(json.toJsonTree(targetDefinition.verticalBounds()));
        inputs.add(json.toJsonTree(targetDefinition.playerSlots().stream().map(slot -> slot.house()).toList()));
        var digest = PackageHashes.sha256(json.toJson(inputs).getBytes(StandardCharsets.UTF_8));
        return new AcousticValidationReceipt.Binding(publicationId, templateId, targetRevision, targetDefinition.artifactRevision(),
            digest, requirements.navigationRequired(), requirements.matchTemplateRequired());
    }
}
