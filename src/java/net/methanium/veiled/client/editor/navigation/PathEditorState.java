package net.methanium.veiled.client.editor.navigation;

import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.navigation.PathLink;

final class PathEditorState {
    private boolean enabled;
    private PathEditorTool.Mode mode = PathEditorTool.Mode.LINK;
    private PathLink.Direction direction = PathLink.Direction.BOTH;
    private PathEditorHit.Endpoint source;
    private UUID splitLink;
    private PathEditorHit hit;
    private long generation;

    boolean enabled() { return enabled; }
    PathEditorHit.Endpoint source() { return source; }
    UUID splitLink() { return splitLink; }
    long generation() { return generation; }
    PathEditorHit hit() { return hit; }
    boolean placing() { return (mode == PathEditorTool.Mode.MOVE && source != null) || splitLink != null; }
    void renderHit(PathEditorHit value) { hit = value; }
    void invalidateHover() { hit = null; }

    void setEnabled(boolean value) {
        if (enabled == value) return;
        enabled = value;
        if (!value) setMode(PathEditorTool.Mode.LINK);
    }

    void setMode(PathEditorTool.Mode next) {
        mode = next;
        clearGesture();
        invalidateHover();
    }

    void setDirection(PathLink.Direction next) {
        setMode(PathEditorTool.Mode.LINK);
        direction = next;
    }

    boolean oneWay() { return direction == PathLink.Direction.FORWARD; }

    private void clearGesture() {
        source = null;
        splitLink = null;
        generation++;
    }

    MapEditorAction click(boolean attack, boolean pending, Function<UUID, PathLink> links) {
        if (!enabled) return null;
        if (mode != PathEditorTool.Mode.LINK) {
            if (!attack) setMode(PathEditorTool.Mode.LINK);
            else if (!pending) return editClick(links);
            return null;
        }
        if (pending || hit == null) return null;
        if (!attack) {
            return switch (hit) {
                case PathEditorHit.Point point -> new MapEditorAction.DeletePathPoint(point.id());
                case PathEditorHit.Link link -> new MapEditorAction.DeletePathLink(link.id());
                case PathEditorHit.Approach approach when approach.explicit() -> new MapEditorAction.EditPathBinding(
                    approach.destinationId(), MapEditorAction.EditPathBinding.Mode.REMOVE, approach.pointId());
                default -> { clearGesture(); yield null; }
            };
        }
        if (hit instanceof PathEditorHit.Endpoint endpoint) {
            if (source == null) source = endpoint;
            else if (source.equals(endpoint)) clearGesture();
            else if (source instanceof PathEditorHit.Point point && endpoint instanceof PathEditorHit.Point other) {
                return new MapEditorAction.ConnectPathPoints(UUID.randomUUID(), point.id(), other.id(), direction);
            } else if (source instanceof PathEditorHit.Point point && endpoint instanceof PathEditorHit.Destination destination) {
                return addApproach(destination, point);
            } else if (source instanceof PathEditorHit.Destination destination && endpoint instanceof PathEditorHit.Point point) {
                return new MapEditorAction.DepartPathDestination(destination.id(), UUID.randomUUID(), UUID.randomUUID(),
                    point.id(), direction);
            }
        } else if (hit instanceof PathEditorHit.Terrain terrain && terrain.supported()) {
            var feet = terrain.feet();
            return new MapEditorAction.CreatePathPoint(UUID.randomUUID(), feet.x(), feet.y(), feet.z());
        }
        return null;
    }

    private static MapEditorAction addApproach(PathEditorHit.Destination destination, PathEditorHit.Point point) {
        return new MapEditorAction.EditPathBinding(destination.id(), MapEditorAction.EditPathBinding.Mode.ADD, point.id());
    }

    boolean inspects(boolean attack) {
        return mode == PathEditorTool.Mode.LINK
            && (attack && hit instanceof PathEditorHit.Approach || !attack && hit instanceof PathEditorHit.Destination);
    }

    private MapEditorAction editClick(Function<UUID, PathLink> links) {
        if (placing()) {
            if (!(hit instanceof PathEditorHit.Terrain terrain) || !terrain.supported()) return null;

            var feet = terrain.feet();
            if (mode == PathEditorTool.Mode.MOVE)
                return new MapEditorAction.MovePathPoint(source.id(), feet.x(), feet.y(), feet.z());
            return new MapEditorAction.SplitPathLink(splitLink, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), feet.x(), feet.y(), feet.z());
        }
        if (mode == PathEditorTool.Mode.PREFERENCE) {
            var link = hit instanceof PathEditorHit.Link hovered ? links.apply(hovered.id()) : null;
            return link == null ? null : new MapEditorAction.SetPathLinkPreference(link.id(), link.preference().next());
        }
        if (mode == PathEditorTool.Mode.MOVE && hit instanceof PathEditorHit.Point point) {
            source = point;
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
        if (mode == PathEditorTool.Mode.PREFERENCE) return hit instanceof PathEditorHit.Link ? "preference_change" : "preference_aim";
        return mode == PathEditorTool.Mode.MOVE
            ? (hit instanceof PathEditorHit.Point ? "move_select" : "move_aim")
            : (hit instanceof PathEditorHit.Link ? "split_select" : "split_aim");
    }

    void accepted(MapEditorAction action, long submittedGeneration) {
        if (submittedGeneration != generation) return;
        if (action instanceof MapEditorAction.MovePathPoint || action instanceof MapEditorAction.SplitPathLink)
            setMode(PathEditorTool.Mode.LINK);
        else if (action instanceof MapEditorAction.ConnectPathPoints || action instanceof MapEditorAction.DepartPathDestination
                || action instanceof MapEditorAction.EditPathBinding binding && binding.mode() == MapEditorAction.EditPathBinding.Mode.ADD
                || action instanceof MapEditorAction.DeletePathPoint removed && new PathEditorHit.Point(removed.pointId()).equals(source)) clearGesture();
    }

    void reconcile(Predicate<UUID> existingPoint, Predicate<UUID> existingLink, Predicate<UUID> existingDestination) {
        invalidateHover();
        boolean missingSource = switch (source) {
            case null -> false;
            case PathEditorHit.Point point -> !existingPoint.test(point.id());
            case PathEditorHit.Destination destination -> !existingDestination.test(destination.id());
        };
        if (missingSource || splitLink != null && !existingLink.test(splitLink))
            setMode(PathEditorTool.Mode.LINK);
    }
}
