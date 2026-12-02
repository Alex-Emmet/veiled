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
        PublicationRequirements requirements, String recoveryId, UUID publicationId, AcousticValidationReceipt acousticReceipt,
        NativeCheckpoint nativeCheckpoint) {
    public record NativeCheckpoint(PathSourceRepository.Revision expected, UUID operation, UUID actor,
            long definitionRevision, String digest, String stagingDirectory) {
        public NativeCheckpoint {
            java.util.Objects.requireNonNull(expected);
            java.util.Objects.requireNonNull(operation);
            java.util.Objects.requireNonNull(actor);
            if (definitionRevision < 1 || digest == null || !digest.matches("[0-9a-f]{64}")
                    || stagingDirectory == null || !stagingDirectory.matches("checkpoint-[0-9]+")) {
                throw new IllegalArgumentException("Invalid native draft checkpoint evidence");
            }
        }
    }

    public MapSaveTransaction(String mapId, String templateId, long targetRevision, MapDefinition targetDefinition,
            SaveKind kind, Stage stage, boolean navigationRequired, PublicationRequirements requirements) {
        this(mapId, templateId, targetRevision, targetDefinition, kind, stage, navigationRequired, requirements, null, null, null, null);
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
        if (nativeCheckpoint != null && (kind != SaveKind.DRAFT || nativeCheckpoint.definitionRevision() != targetRevision
                || !nativeCheckpoint.operation().equals(publicationId))) {
            throw new IllegalArgumentException("Native checkpoint evidence belongs to another save");
        }
    }

    public MapSaveTransaction(String mapId, String templateId, long targetRevision, MapDefinition targetDefinition, Stage stage) {
        this(mapId, templateId, targetRevision, targetDefinition, SaveKind.DRAFT, stage);
    }

    public MapSaveTransaction withStage(Stage value) {
        return new MapSaveTransaction(mapId, templateId, targetRevision, targetDefinition, kind, value,
            navigationRequired, requirements, recoveryId, publicationId, acousticReceipt, nativeCheckpoint);
    }

    public MapSaveTransaction withRecoveryId(String value) {
        return new MapSaveTransaction(mapId, templateId, targetRevision, targetDefinition, kind, stage,
            navigationRequired, requirements, value, publicationId, acousticReceipt, nativeCheckpoint);
    }

    MapSaveTransaction withPublicationId(UUID id) {
        return new MapSaveTransaction(mapId, templateId, targetRevision, targetDefinition, kind, stage,
            navigationRequired, requirements, recoveryId, id, acousticReceipt, nativeCheckpoint);
    }

    MapSaveTransaction withAcousticReceipt(AcousticValidationReceipt receipt) {
        receipt.requireBinding(acousticBinding());
        return new MapSaveTransaction(mapId, templateId, targetRevision, targetDefinition, kind, stage,
            navigationRequired, requirements, recoveryId, publicationId, receipt, nativeCheckpoint);
    }

    MapSaveTransaction withNativeCheckpoint(NativeCheckpoint checkpoint) {
        return new MapSaveTransaction(mapId, templateId, targetRevision, targetDefinition, kind, stage,
            navigationRequired, requirements, recoveryId, publicationId, acousticReceipt, checkpoint);
    }

    MapSaveTransaction withTargetDefinition(MapDefinition definition) {
        return new MapSaveTransaction(mapId, templateId, targetRevision, definition, kind, stage,
            navigationRequired, requirements, recoveryId, publicationId, acousticReceipt, nativeCheckpoint);
    }

    AcousticValidationReceipt.Binding acousticBinding() {
        return acousticBinding(targetDefinition, mapId, templateId, publicationId, targetRevision, requirements);
    }

    static AcousticValidationReceipt.Binding acousticBinding(MapDefinition definition, UUID operation, long sourceOrdinal,
            PublicationRequirements requirements) {
        return acousticBinding(definition, definition.id(), definition.worldTemplateId(), operation, sourceOrdinal, requirements);
    }

    private static AcousticValidationReceipt.Binding acousticBinding(MapDefinition definition, String mapId, String templateId,
            UUID operation, long sourceOrdinal, PublicationRequirements requirements) {
        var json = MapJson.geometryV1().create();
        var inputs = new com.google.gson.JsonArray();
        inputs.add(mapId);
        inputs.add(templateId);
        inputs.add(definition.artifactRevision());
        inputs.add(definition.kind().name());
        inputs.add(json.toJsonTree(definition.playArea(), PlayArea.class));
        inputs.add(json.toJsonTree(definition.verticalBounds()));
        inputs.add(json.toJsonTree(definition.playerSlots().stream().map(slot -> slot.house()).toList()));
        var digest = PackageHashes.sha256(json.toJson(inputs).getBytes(StandardCharsets.UTF_8));
        return new AcousticValidationReceipt.Binding(operation, templateId, sourceOrdinal,
            definition.artifactRevision(), digest, requirements.navigationRequired(), requirements.matchTemplateRequired());
    }
}
