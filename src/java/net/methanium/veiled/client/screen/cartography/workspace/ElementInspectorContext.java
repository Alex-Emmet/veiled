package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;

import java.util.function.IntConsumer;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapPage;

interface ElementInspectorContext extends InspectorWidgets {
    MapPage page();
    CartographyDefinition definition();
    CartographyInspectorFields fields();
    CartographyEditorForms.FormDraft formDraft(CartographyEditorForms.FormKey key);
    long cartographyRevision();
    CartographyPaintSettings paintSettings();
    void openColorPicker(int initialColor, IntConsumer onApply);
    MapElement selectedElement();
    void deleteSelection();
    boolean selectionRevisionCurrent();
    void openLinkInspector();
    void chooseLinkDestination();
    void useLabelInspector();
    void useDrawingInspector();
    boolean isEditingLabel(String elementId);
    boolean isEditingLink(String hotspotId);
    boolean formDirty(CartographyEditorForms.FormKey key);
    boolean formPending(CartographyEditorForms.FormKey key);
    void discardForm(CartographyEditorForms.FormKey key);
    void confirmDiscard(Runnable confirmed);
    void rebuild();
}
