package net.methanium.veiled.client.editor.navigation;

import java.util.UUID;
import java.util.function.Predicate;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.navigation.PathLink;

final class PathEditorState {
    private boolean enabled;
    private UUID source;
    private PathEditorHit hit;
    private long generation;

    boolean enabled() { return enabled; }
    UUID source() { return source; }
    long generation() { return generation; }
    PathEditorHit hit() { return hit; }
    void renderHit(PathEditorHit value) { hit = value; }
    void invalidateHover() { hit = null; }

    void setEnabled(boolean value) {
        if (enabled == value) return;
        enabled = value;
        cancelLink();
        invalidateHover();
    }

    void cancelLink() {
        source = null;
        generation++;
    }

    MapEditorAction click(boolean attack, boolean pending) {
        if (!enabled || pending || hit == null) return null;
        if (!attack) {
            return switch (hit) {
                case PathEditorHit.Point point -> new MapEditorAction.DeletePathPoint(point.id());
                case PathEditorHit.Link link -> new MapEditorAction.DeletePathLink(link.id());
                default -> { cancelLink(); yield null; }
            };
        }
        if (hit instanceof PathEditorHit.Point point) {
            if (source == null) source = point.id();
            else if (source.equals(point.id())) cancelLink();
            else return new MapEditorAction.ConnectPathPoints(UUID.randomUUID(), source, point.id(), PathLink.Direction.BOTH);
        } else if (hit instanceof PathEditorHit.Terrain terrain && terrain.supported()) {
            var feet = terrain.feet();
            return new MapEditorAction.CreatePathPoint(UUID.randomUUID(), feet.x(), feet.y(), feet.z());
        }
        return null;
    }

    void accepted(MapEditorAction action, long submittedGeneration) {
        if (submittedGeneration == generation && (action instanceof MapEditorAction.ConnectPathPoints
                || action instanceof MapEditorAction.DeletePathPoint removed && removed.pointId().equals(source))) cancelLink();
    }

    void reconcile(Predicate<UUID> existingPoint) {
        invalidateHover();
        if (source != null && !existingPoint.test(source)) cancelLink();
    }
}
