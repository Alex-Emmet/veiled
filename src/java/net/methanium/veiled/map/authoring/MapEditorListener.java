package net.methanium.veiled.map.authoring;

import java.util.UUID;

public interface MapEditorListener {
    MapEditorListener NO_OP = new MapEditorListener() {};

    default void opened(UUID administrator, MapEditorStatus status) {}
    default void changed(UUID administrator, MapEditorStatus status) {}
    default void progress(UUID administrator, UUID sessionId, net.methanium.veiled.map.authoring.progress.EditorSaveProgress progress) {}
    default void closed(UUID administrator, UUID sessionId) {}
}
