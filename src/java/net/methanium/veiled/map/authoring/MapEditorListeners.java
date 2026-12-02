package net.methanium.veiled.map.authoring;

import java.util.UUID;
import java.util.List;

import net.methanium.veiled.Veiled;

public final class MapEditorListeners {
    private MapEditorListeners() {}

    public static MapEditorListener combine(MapEditorListener... listeners) {
        List<MapEditorListener> copy = List.of(listeners);
        return new MapEditorListener() {
            @Override
            public void opened(UUID administrator, MapEditorStatus status) {
                for (MapEditorListener listener : copy) safely("opened", listener, administrator,
                    () -> listener.opened(administrator, status));
            }

            @Override
            public void changed(UUID administrator, MapEditorStatus status) {
                for (MapEditorListener listener : copy) safely("changed", listener, administrator,
                    () -> listener.changed(administrator, status));
            }

            @Override
            public void progress(UUID administrator, UUID sessionId, net.methanium.veiled.map.authoring.progress.EditorSaveProgress progress) {
                for (MapEditorListener listener : copy) safely("progress", listener, administrator,
                    () -> listener.progress(administrator, sessionId, progress));
            }

            @Override
            public void closed(UUID administrator, UUID sessionId) {
                for (MapEditorListener listener : copy) safely("closed", listener, administrator,
                    () -> listener.closed(administrator, sessionId));
            }
        };
    }

    private static void safely(String event, MapEditorListener listener, UUID administrator, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException failure) {
            Veiled.LOGGER.error("Map editor listener {} failed during {} for administrator {}",
                listener.getClass().getName(), event, administrator, failure);
        }
    }
}
