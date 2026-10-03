package net.methanium.veiled.map;

import java.util.UUID;

public record MapSaveRequest(UUID editor, UUID sessionId, long draftRevision, long worldRevision,
        MapDefinition definition, boolean exitAfterSave) {}
