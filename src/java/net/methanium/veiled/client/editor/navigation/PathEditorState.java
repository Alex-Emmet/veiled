package net.methanium.veiled.client.editor.navigation;

import java.util.UUID;
import java.util.function.Predicate;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.navigation.PathLink;

final class PathEditorState {
    private boolean enabled;
    private PathEditorTool.Mode mode = PathEditorTool.Mode.LINK;
    private UUID source;
    private UUID splitLink;
    private PathEditorHit hit;
    private long generation;

    boolean enabled() { return enabled; }
    UUID source() { return source; }
    UUID splitLink() { return splitLink; }
    long generation() { return generation; }
    PathEditorHit hit() { return hit; }
    boolean placing() { return (mode == PathEditorTool.Mode.MOVE && source != null) || splitLink != null; }
    void renderHit(PathEditorHit value) { hit = value; }
    void invalidateHover() { hit = null; }

    void setEnabled(boolean value) {
        if (enabled == value) return;
        enabled = value;
        setMode(PathEditorTool.Mode.LINK);
    }

    void setMode(PathEditorTool.Mode next) {
        mode = next;
        clearGesture();
        invalidateHover();
    }

    private void clearGesture() {
        source = null;
        splitLink = null;
        generation++;
    }

    MapEditorAction click(boolean attack, boolean pending) {
        if (!enabled) return null;
        if (mode != PathEditorTool.Mode.LINK) {
            if (!attack) setMode(PathEditorTool.Mode.LINK);
            else if (!pending) return editClick();
            return null;
        }
        if (pending || hit == null) return null;
        if (!attack) {
            return switch (hit) {
                case PathEditorHit.Point point -> new MapEditorAction.DeletePathPoint(point.id());
                case PathEditorHit.Link link -> new MapEditorAction.DeletePathLink(link.id());
                default -> { clearGesture(); yield null; }
            };
        }
        if (hit instanceof PathEditorHit.Point point) {
            if (source == null) source = point.id();
            else if (source.equals(point.id())) clearGesture();
            else return new MapEditorAction.ConnectPathPoints(UUID.randomUUID(), source, point.id(), PathLink.Direction.BOTH);
        } else if (hit instanceof PathEditorHit.Terrain terrain && terrain.supported()) {
            var feet = terrain.feet();
            return new MapEditorAction.CreatePathPoint(UUID.randomUUID(), feet.x(), feet.y(), feet.z());
        }
        return null;
    }

    private MapEditorAction editClick() {
        if (placing()) {
            if (!(hit instanceof PathEditorHit.Terrain terrain) || !terrain.supported()) return null;

            var feet = terrain.feet();
            if (mode == PathEditorTool.Mode.MOVE)
                return new MapEditorAction.MovePathPoint(source, feet.x(), feet.y(), feet.z());
            return new MapEditorAction.SplitPathLink(splitLink, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), feet.x(), feet.y(), feet.z());
        }
        if (mode == PathEditorTool.Mode.MOVE && hit instanceof PathEditorHit.Point point) {
            source = point.id();
            invalidateHover();
        } else if (mode == PathEditorTool.Mode.SPLIT && hit instanceof PathEditorHit.Link link) {
            splitLink = link.id();
            invalidateHover();
        }
        return null;
    }

    String editHint() {
        if (mode == PathEditorTool.Mode.LINK) return null;
        if (placing()) {
            if (!(hit instanceof PathEditorHit.Terrain terrain) || !terrain.supported()) return "edit_placement";

            return mode == PathEditorTool.Mode.MOVE ? "move_place" : "split_place";
        }
        return mode == PathEditorTool.Mode.MOVE
            ? (hit instanceof PathEditorHit.Point ? "move_select" : "move_aim")
            : (hit instanceof PathEditorHit.Link ? "split_select" : "split_aim");
    }

    void accepted(MapEditorAction action, long submittedGeneration) {
        if (submittedGeneration != generation) return;
        if (action instanceof MapEditorAction.MovePathPoint || action instanceof MapEditorAction.SplitPathLink)
            setMode(PathEditorTool.Mode.LINK);
        else if (action instanceof MapEditorAction.ConnectPathPoints
                || action instanceof MapEditorAction.DeletePathPoint removed && removed.pointId().equals(source)) clearGesture();
    }

    void reconcile(Predicate<UUID> existingPoint, Predicate<UUID> existingLink) {
        invalidateHover();
        if ((source != null && !existingPoint.test(source)) || (splitLink != null && !existingLink.test(splitLink)))
            setMode(PathEditorTool.Mode.LINK);
    }
}
