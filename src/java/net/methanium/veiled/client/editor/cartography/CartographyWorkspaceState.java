package net.methanium.veiled.client.editor.cartography;

import java.util.UUID;
import net.methanium.veiled.network.view.cartography.MapEditorView;

public final class CartographyWorkspaceState {
    public enum Inspector { DRAWING, PAGE, LABEL, LINK, PROJECTION, REGIONS, SETTINGS, WORLD_BRUSH }
    public record Revisions(UUID session, long draft, long view, long cartography) {}
    private Revisions revisions;
    private Inspector inspector = Inspector.DRAWING;
    private String page, object, region;
    private net.methanium.veiled.map.cartography.model.MapHotspot link;
    private long selectionDraft = -1;
    private long formDraft = -1;

    public void accept(MapEditorView view) {
        if (revisions != null && !revisions.session().equals(view.sessionId())) clear();
        revisions = new Revisions(view.sessionId(), view.draftRevision(), view.viewRevision(), view.cartography().revision());
    }
    public void clear() { revisions = null; inspector = Inspector.DRAWING; page = null; object = null; region = null; link = null; selectionDraft = -1; formDraft = -1; }
    public Inspector inspector() { return inspector; }
    public void inspector(Inspector value) { inspector = java.util.Objects.requireNonNull(value); }
    public Revisions revisions() { return revisions; }
    public String page() { return page; }
    public void page(String value) { page = value; }
    public String region() { return region; }
    public void region(String value) { region = value; }
    public net.methanium.veiled.map.cartography.model.MapHotspot link() { return link; }
    public void link(net.methanium.veiled.map.cartography.model.MapHotspot value) { link = value; }
    public String object() { return object; }
    public void object(String value) { object = value; selectionDraft = revisions == null || value == null ? -1 : revisions.draft(); }
    public long formDraft() { return formDraft; }
    public void formDraft(long value) { formDraft = value; }
    public long selectionDraft() { return selectionDraft; }
    public void selectionDraft(long value) { selectionDraft = value; }
}
