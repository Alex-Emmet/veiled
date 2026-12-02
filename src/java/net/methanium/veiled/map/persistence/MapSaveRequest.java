package net.methanium.veiled.map.persistence;

import java.util.UUID;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.EditorCaptureIdentity;

public record MapSaveRequest(EditorCaptureIdentity capture, UUID initiatedBy, MapDefinition definition,
        MapSaveTransaction.SaveKind kind) {}
