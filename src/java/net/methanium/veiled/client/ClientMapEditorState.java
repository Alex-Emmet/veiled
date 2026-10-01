package net.methanium.veiled.client;

import java.util.UUID;

import net.methanium.veiled.network.view.MapEditorView;

public final class ClientMapEditorState {
    private static MapEditorView view;
    private static final java.util.Set<String> hiddenOverlays = new java.util.HashSet<>(java.util.Set.of("order", "pairing"));

    public static boolean overlay(String name) { return !hiddenOverlays.contains(name); }

    public static void overlay(String name, boolean enabled) {
        if (enabled) hiddenOverlays.remove(name);
        else hiddenOverlays.add(name);
    }

    private ClientMapEditorState() {}

    public static MapEditorView view() {
        return view;
    }

    public static void update(MapEditorView incoming) {
        if (view != null && view.sessionId().equals(incoming.sessionId())
                && incoming.revision() < view.revision()) return;
        view = incoming;
    }

    public static void close(UUID sessionId) {
        if (view != null && view.sessionId().equals(sessionId)) view = null;
    }

    public static void clear() {
        view = null;
        hiddenOverlays.clear();
        hiddenOverlays.addAll(java.util.Set.of("order", "pairing"));
    }
}
