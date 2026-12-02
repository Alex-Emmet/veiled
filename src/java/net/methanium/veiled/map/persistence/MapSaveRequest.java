package net.methanium.veiled.map.persistence;

import net.methanium.veiled.map.model.MapDefinition;

import java.util.UUID;

public record MapSaveRequest(UUID workspaceId, UUID initiatedBy, long documentRevision, long worldRevision,
        MapDefinition definition, MapSaveTransaction.SaveKind kind, boolean exitAfterSave) {}
