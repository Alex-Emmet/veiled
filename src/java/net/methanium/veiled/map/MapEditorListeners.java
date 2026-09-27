package net.methanium.veiled.map;

import java.util.UUID;

public final class MapEditorListeners {
    private MapEditorListeners() {}

    public static MapEditorListener combine(MapEditorListener... listeners) {
        return new MapEditorListener() {
            @Override
            public void opened(UUID administrator, MapEditorStatus status) {
                for (MapEditorListener listener : listeners) listener.opened(administrator, status);
            }

            @Override
            public void changed(UUID administrator, MapEditorStatus status) {
                for (MapEditorListener listener : listeners) listener.changed(administrator, status);
            }

            @Override
            public void closed(UUID administrator, UUID sessionId) {
                for (MapEditorListener listener : listeners) listener.closed(administrator, sessionId);
            }
        };
    }
}
