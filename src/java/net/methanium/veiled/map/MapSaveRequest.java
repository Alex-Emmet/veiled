package net.methanium.veiled.map;

import java.util.UUID;

public record MapSaveRequest(UUID workspaceId, UUID initiatedBy, long documentRevision, long worldRevision,
        MapDefinition definition, MapSaveTransaction.SaveKind kind, boolean exitAfterSave) {}
