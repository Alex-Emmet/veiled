package net.methanium.veiled.client.editor.cartography;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.map.cartography.editing.CartographyIssueTarget;
import net.methanium.veiled.network.view.cartography.MapEditorIssueView;
import net.methanium.veiled.network.view.cartography.MapEditorView;

public final class CartographyFocus {
    private sealed interface Request permits Issue, Direct { UUID sessionId(); }
    private record Issue(UUID sessionId, net.methanium.veiled.map.authoring.diagnostic.EditorIssueKey key) implements Request {}
    private record Direct(UUID sessionId, CartographyIssueTarget target) implements Request {}
    private Request pending;

    public void issue(MapEditorView view, MapEditorIssueView issue) {
        if (view != null) pending = new Issue(view.sessionId(), net.methanium.veiled.client.editor.ClientMapEditorState.validation().keyFor(view, issue));
    }
    public void direct(MapEditorView view, CartographyIssueTarget target) {
        if (view != null) pending = new Direct(view.sessionId(), target);
    }
    public void clear() { pending = null; }

    public static net.methanium.veiled.network.view.cartography.MapEditorRegionView worldTarget(
            MapEditorView view, net.methanium.veiled.map.authoring.target.EditorTarget target) {
        return switch (target.kind()) {
            case DAY_SPAWN -> view.daySpawn();
            case MEETING_AREA -> view.meetingArea();
            case HOUSE -> target.index() < view.slots().size() ? view.slots().get(target.index()).house() : null;
            case SEAT -> target.index() < view.slots().size() ? view.slots().get(target.index()).seat() : null;
            case EXECUTION -> target.index() < view.executionPositions().size() ? view.executionPositions().get(target.index()) : null;
        };
    }

    public CartographyIssueTarget take(MapEditorView view) {
        var request = pending;
        pending = null;
        if (request == null || view == null || !view.sessionId().equals(request.sessionId())) return null;
        if (request instanceof Direct direct) return present(direct.target()) ? direct.target() : null;
        var issue = (Issue) request;
        var worklist = net.methanium.veiled.client.editor.ClientMapEditorState.validation();
        if (issue.key() == null) return null;
        if (Objects.equals(issue.key(), worklist.selectedKey())
                && worklist.state(view) != net.methanium.veiled.client.editor.validation.EditorValidationWorklist.State.REPORTED) return null;
        var current = worklist.resolve(view, issue.key());
        return current == null || !present(current.cartography()) ? null : current.cartography();
    }

    private static boolean present(CartographyIssueTarget target) {
        var book = net.methanium.veiled.client.editor.ClientMapEditorState.cartography();
        if (target == null || book == null) return false;
        var page = book.page(target.pageId());
        if (page == null) return false;
        return switch (target.section()) {
            case "hotspots" -> page.hotspots().stream().anyMatch(value -> value.id().equals(target.objectId()));
            case "drawing.elements" -> page.drawing().elements().stream().anyMatch(value -> value.id().equals(target.objectId()));
            case "worldRegions" -> page.worldRegions().stream().anyMatch(value -> value.id().equals(target.objectId()));
            default -> true;
        };
    }
}
