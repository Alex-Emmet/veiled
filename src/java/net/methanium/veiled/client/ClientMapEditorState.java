package net.methanium.veiled.client;

import java.util.UUID;

import net.methanium.veiled.network.view.MapEditorView;
import net.methanium.veiled.map.EditorTarget;
import net.methanium.veiled.map.EditorTargetKind;

public final class ClientMapEditorState {
    private static MapEditorView view;
    private static EditorTarget selectedTarget;
    private static boolean pointing;
    private static net.methanium.veiled.network.view.MapEditorIssueView focusedIssue;

    public static void focusIssue(net.methanium.veiled.network.view.MapEditorIssueView issue) {
        focusedIssue = view != null && view.issues().contains(issue) ? issue : null;
    }

    public static net.methanium.veiled.map.validation.IssueLocation issueLocation() {
        return view != null && focusedIssue != null && view.issues().contains(focusedIssue) ? focusedIssue.location() : null;
    }
    private static net.methanium.veiled.client.screen.MapEditorScreen panel;

    public static net.methanium.veiled.client.screen.MapEditorScreen panel() {
        if (panel == null) panel = new net.methanium.veiled.client.screen.MapEditorScreen();
        return panel;
    }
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

    public static EditorTarget selectedTarget() { return selectedTarget; }
    public static void select(EditorTarget target) { selectedTarget = target; }
    public static boolean pointing() { return pointing; }
    public static void togglePointing() { pointing = view != null && selectedTarget != null && !pointing; }
    public static void setPointing(boolean value) { pointing = value && view != null && selectedTarget != null; }

    public static void update(MapEditorView incoming) {
        boolean newSession = view == null || !view.sessionId().equals(incoming.sessionId());
        if (!newSession && incoming.viewRevision() < view.viewRevision()) return;
        view = incoming;
        if (newSession || focusedIssue != null && !incoming.issues().contains(focusedIssue)) focusedIssue = null;
        if (newSession) {
            panel = null;
            selectedTarget = null;
            pointing = false;
            return;
        }
        if (selectedTarget != null && !exists(incoming, selectedTarget)) {
            selectedTarget = null;
            pointing = false;
        }
    }

    private static boolean exists(MapEditorView view, EditorTarget target) {
        return switch (target.kind()) {
            case DAY_SPAWN, MEETING_AREA -> true;
            case HOUSE, SEAT -> target.index() < view.slots().size();
            case EXECUTION -> target.index() < view.executionPositions().size();
        };
    }

    public static void close(UUID sessionId) {
        if (view != null && view.sessionId().equals(sessionId)) {
            view = null;
            focusedIssue = null;
            panel = null;
            selectedTarget = null;
            pointing = false;
        }
    }

    public static void clear() {
        view = null;
        focusedIssue = null;
        panel = null;
        selectedTarget = null;
        pointing = false;
        hiddenOverlays.clear();
        hiddenOverlays.addAll(java.util.Set.of("order", "pairing"));
    }
}
