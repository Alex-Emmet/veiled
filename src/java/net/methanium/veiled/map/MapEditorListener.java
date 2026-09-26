package net.methanium.veiled.map;

import java.util.UUID;

public interface MapEditorListener {
    MapEditorListener NO_OP = new MapEditorListener() {};

    default void opened(UUID administrator, MapEditorStatus status) {}
    default void changed(UUID administrator, MapEditorStatus status) {}
    default void closed(UUID administrator, UUID sessionId) {}
}
