package net.methanium.veiled.map.authoring;

import java.util.UUID;

public final class MapEditorSession {
    private final UUID administrator;
    private final UUID sessionId = UUID.randomUUID();
    private final MapEditorWorkspace workspace;

    public MapEditorSession(UUID administrator, MapEditorWorkspace workspace) {
        this.administrator = administrator;
        this.workspace = workspace;
    }

    public UUID administrator() { return administrator; }
    public UUID sessionId() { return sessionId; }
    public MapEditorDocument document() { return workspace.document(); }
    public MapEditorWorkspace workspace() { return workspace; }
}
