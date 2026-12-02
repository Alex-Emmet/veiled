package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.cartography.ClientEditorOverlays;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.ObjectKind;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapHotspotAction;
import net.methanium.veiled.map.cartography.model.MapLabelStyle;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapPolygons;
import net.minecraft.network.chat.Component;

final class CartographyElementInspector {
    interface Ui extends ElementInspectorContext {}

    private final Ui ui;
    private String sourcePageId;
    private String destinationPageId;
    private MapPoint arrivalPoint;
    private MapPoint labelPosition;
    private boolean replacingLink;
    private boolean reciprocal;
    private boolean choosingDestination;
    private boolean choosingArrival;
    private String creatingLabelId;

    CartographyElementInspector(Ui ui) { this.ui = ui; }

    void labelPosition(MapPoint point) {
        labelPosition = point;
        creatingLabelId = UUID.randomUUID().toString();
    }
    MapPoint labelPosition() { return labelPosition; }
    String creatingLabelId() { return creatingLabelId; }
    boolean choosingDestination() { return choosingDestination; }
    boolean choosingArrival() { return choosingArrival; }
    boolean hasLink() { return selectedHotspot() != null; }
    boolean selectingArrival() { return choosingArrival; }
    String destinationPageId() { return destinationPageId; }
    String sourcePageId() { return sourcePageId; }
    MapHotspot selectedHotspot() { return net.methanium.veiled.client.editor.ClientMapEditorState.cartographyWorkspace().link(); }
    MapPoint arrivalPoint() { return arrivalPoint; }
    boolean replacingLink() { return replacingLink; }

    MapPage canvasPage(CartographyDefinition definition, MapPage source) {
        return choosingArrival && definition != null ? definition.page(destinationPageId) : source;
    }

    void chooseDestination(String pageId) {
        destinationPageId = pageId;
        arrivalPoint = null;
        choosingDestination = false;
        choosingArrival = true;
    }

    void selectArrival() { choosingArrival = true; }
    void arrivalPoint(MapPoint point) { arrivalPoint = point; }

    void clearLink() {
        net.methanium.veiled.client.editor.ClientMapEditorState.cartographyWorkspace().link(null);
        sourcePageId = null;
        destinationPageId = null;
        arrivalPoint = null;
        replacingLink = reciprocal = choosingDestination = choosingArrival = false;
    }

    void openLink(MapPage source, MapHotspot hotspot, boolean existing) {
        sourcePageId = source.id();
        net.methanium.veiled.client.editor.ClientMapEditorState.cartographyWorkspace().link(hotspot);
        replacingLink = existing;
        MapHotspotAction.OpenPage action = (MapHotspotAction.OpenPage) hotspot.action();
        destinationPageId = action.pageId();
        arrivalPoint = replacingLink ? action.focus() : null;
        reciprocal = !replacingLink;
        choosingDestination = choosingArrival = false;
        ui.openLinkInspector();
    }

    void buildLabel() {
        MapElement selected = ui.selectedElement();
        MapElement.Label label = selected instanceof MapElement.Label existing ? existing : null;
        String selectedId = ClientMapEditorState.cartographyWorkspace().object();
        if (label == null && selectedId != null) {
            var pin = ClientMapEditorState.pinCartographyObject(ui.page().id(), ObjectKind.LABEL, selectedId);
            unresolvedPin(pin, new CartographyEditorForms.FormKey(ui.page().id(), "LABEL", selectedId));
            return;
        }
        if (label == null && creatingLabelId == null) creatingLabelId = UUID.randomUUID().toString();
        String formId = label == null ? creatingLabelId : label.id();
        String section = label == null ? "LABEL_CREATE" : "LABEL";
        var form = ui.fields().bind(new CartographyEditorForms.FormKey(ui.page().id(), section, formId),
            label, ui.cartographyRevision());
        form.field("screen.veiled.cartography.text", label == null ? "" : label.text(), CartographyLimits.LABEL_LENGTH,
            text -> !text.isBlank());
        String colorKey = "screen.veiled.cartography.color";
        int initialColor = label == null ? ui.paintSettings().color() : label.color();
        form.field(colorKey, "#%06X".formatted(initialColor & 0xFFFFFF), 9, MapColorPickerScreen::valid);
        if (!form.pending()) ui.action("screen.veiled.cartography.choose_label_color", () -> {
            String current = form.value(colorKey);
            int pickerColor = MapColorPickerScreen.valid(current) ? MapColorPickerScreen.parse(current) : initialColor;
            ui.openColorPicker(pickerColor, selectedColor -> {
                if (form.pending()) return;
                form.set(colorKey, "#%06X".formatted(selectedColor & 0xFFFFFF));
                ui.rebuild();
            });
        });
        MapLabelStyle style = label == null ? MapLabelStyle.DEFAULT : label.style();
        form.field("screen.veiled.cartography.label_category", style.category(), CartographyLimits.NAME_LENGTH, text -> true);
        form.field("screen.veiled.cartography.minimum_zoom", Double.toString(style.minimumZoom()), 24,
            text -> finiteRange(text, 0, 32));
        form.field("screen.veiled.cartography.maximum_zoom", Double.toString(style.maximumZoom()), 24,
            text -> finiteRange(text, 0, 32));
        form.field("screen.veiled.cartography.priority", Integer.toString(style.priority()), 11, InspectorWidgets::integer);
        ui.action("screen.veiled.cartography.apply_label", () -> ui.checked(() -> {
            if (!ui.selectionRevisionCurrent()) throw CartographyValidator.invalid("stale");
            if (form.value("screen.veiled.cartography.text").isBlank()
                    || !MapColorPickerScreen.valid(form.value("screen.veiled.cartography.color"))) throw new IllegalArgumentException();
            MapElement.Label replacement = new MapElement.Label(formId,
                label == null ? labelPosition : label.position(), form.value("screen.veiled.cartography.text"),
                MapColorPickerScreen.parse(form.value("screen.veiled.cartography.color")),
                new MapLabelStyle(form.value("screen.veiled.cartography.label_category"),
                    form.decimal("screen.veiled.cartography.minimum_zoom"),
                    form.decimal("screen.veiled.cartography.maximum_zoom"),
                    form.number("screen.veiled.cartography.priority")));
            MapEditorAction action = label == null
                ? new MapEditorAction.AddMapElement(ui.page().id(), replacement)
                : new MapEditorAction.ReplaceMapElement(ui.page().id(), replacement);
            form.apply(action, () -> {
                creatingLabelId = null;
                if (ui.isEditingLabel(replacement.id())) ui.useDrawingInspector();
            });
        }));
        if (label != null) ui.action("screen.veiled.cartography.delete", ui::deleteSelection);
    }

    MapElement.Label previewLabel() {
        MapPage page = ui.page();
        if (page == null) return null;
        MapElement selected = ui.selectedElement();
        MapElement.Label existing = selected instanceof MapElement.Label label ? label : null;
        String id = existing != null ? existing.id() : creatingLabelId;
        MapPoint position = existing != null ? existing.position() : labelPosition;
        if (id == null || position == null) return null;
        String section = existing == null ? "LABEL_CREATE" : "LABEL";
        var draft = ui.formDraft(new CartographyEditorForms.FormKey(page.id(), section, id));
        if (draft == null) return null;
        String prefix = "screen.veiled.cartography.";
        String text = draft.value(prefix + "text");
        String color = draft.value(prefix + "color");
        String category = draft.value(prefix + "label_category");
        String minZoom = draft.value(prefix + "minimum_zoom");
        String maxZoom = draft.value(prefix + "maximum_zoom");
        String priority = draft.value(prefix + "priority");
        if (text == null || text.isBlank() || !MapColorPickerScreen.valid(color) || category == null
                || minZoom == null || maxZoom == null || priority == null) return null;
        try {
            var style = new MapLabelStyle(category, Double.parseDouble(minZoom), Double.parseDouble(maxZoom), Integer.parseInt(priority));
            return new MapElement.Label(id, position, text, MapColorPickerScreen.parse(color), style);
        } catch (IllegalArgumentException failure) {
            return null;
        }
    }

    ClientEditorOverlays.Pinned linkPin() {
        var hotspot = selectedHotspot();
        if (!replacingLink || hotspot == null) return null;
        return ClientMapEditorState.pinCartographyObject(sourcePageId, ObjectKind.HOTSPOT, hotspot.id());
    }

    MapHotspot authoritativeLink() {
        var pin = linkPin();
        return pin == null ? selectedHotspot() : pin.value() instanceof MapHotspot hotspot ? hotspot : null;
    }

    void buildLink() {
        var selected = selectedHotspot();
        MapHotspot hotspot = authoritativeLink();
        if (hotspot == null) {
            var pin = linkPin();
            if (pin == null) return;
            unresolvedPin(pin, new CartographyEditorForms.FormKey(sourcePageId, "LINK", selected.id()));
            return;
        }
        var form = ui.fields().bind(new CartographyEditorForms.FormKey(sourcePageId, "LINK", hotspot.id()),
            hotspot, ui.cartographyRevision());
        form.field("screen.veiled.cartography.region_name", hotspot.label(), CartographyLimits.NAME_LENGTH, text -> !text.isBlank());
        form.field("screen.veiled.cartography.priority", Integer.toString(hotspot.priority()), 11, InspectorWidgets::integer);
        MapPage target = ui.definition().page(destinationPageId);
        ui.caption(target == null ? "?" : target.displayName());
        ui.action("screen.veiled.cartography.link_target", () -> {
            choosingDestination = true; choosingArrival = false; ui.chooseLinkDestination();
        });
        ui.action("screen.veiled.cartography.select_arrival", () -> { selectArrival(); ui.rebuild(); });
        if (arrivalPoint != null) ui.caption("%d, %d".formatted((int) arrivalPoint.x(), (int) arrivalPoint.y()));
        if (choosingArrival) ui.action("screen.veiled.cartography.return_source", () -> { choosingArrival = false; ui.rebuild(); });
        if (!replacingLink) ui.action(reciprocal ? "screen.veiled.cartography.reverse_on" : "screen.veiled.cartography.reverse_off",
            () -> { reciprocal = !reciprocal; ui.rebuild(); });
        ui.action("screen.veiled.cartography.apply_link", () -> ui.checked(this::applyLink));
        var linkKey = new CartographyEditorForms.FormKey(sourcePageId, "LINK", hotspot.id());
        if (!ui.formPending(linkKey)) ui.action("gui.cancel", () -> {
            var key = linkKey;
            Runnable cancel = () -> {
                ui.discardForm(key);
                clearLink();
                ui.useDrawingInspector();
            };
            if (ui.formDirty(key)) ui.confirmDiscard(cancel);
            else cancel.run();
        });
        if (replacingLink) ui.action("screen.veiled.cartography.delete", ui::deleteSelection);
    }

    private void applyLink() {
        MapHotspot original = authoritativeLink();
        if (original == null) throw CartographyValidator.invalid("stale");
        CartographyDefinition definition = ui.definition();
        MapPage target = definition.page(destinationPageId);
        if (!ui.selectionRevisionCurrent()) throw CartographyValidator.invalid("stale");
        if (target == null) throw CartographyValidator.invalid("link");
        if (!CartographyValidator.inside(target, arrivalPoint)) throw CartographyValidator.invalid("focus");
        var form = ui.fields().bind(new CartographyEditorForms.FormKey(sourcePageId, "LINK", original.id()),
            original, ui.cartographyRevision());
        if (form.value("screen.veiled.cartography.region_name").isBlank()) throw new IllegalArgumentException();

        MapHotspot replacement = new MapHotspot(original.id(), form.value("screen.veiled.cartography.region_name"), original.polygon(),
            form.number("screen.veiled.cartography.priority"), new MapHotspotAction.OpenPage(destinationPageId, arrivalPoint));
        MapEditorAction action = replacingLink
            ? new MapEditorAction.ReplaceMapHotspot(sourcePageId, replacement)
            : new MapEditorAction.AddMapHotspot(sourcePageId, replacement);
        if (reciprocal && !replacingLink) {
            int left = Math.clamp((int) arrivalPoint.x() - 3, 0, target.width() - 1);
            int top = Math.clamp((int) arrivalPoint.y() - 3, 0, target.height() - 1);
            int right = Math.min(target.width(), left + 6);
            int bottom = Math.min(target.height(), top + 6);
            MapHotspot reverse = new MapHotspot(UUID.randomUUID().toString(), replacement.label(), List.of(
                new MapPoint(left, top), new MapPoint(right, top), new MapPoint(right, bottom), new MapPoint(left, bottom)),
                replacement.priority(), new MapHotspotAction.OpenPage(sourcePageId, MapPolygons.interiorPoint(original.polygon())));
            action = new MapEditorAction.AddReciprocalMapHotspot(sourcePageId, replacement, reverse);
        }
        String submittedHotspotId = original.id();
        form.apply(action, () -> {
            boolean stillEditing = ui.isEditingLink(submittedHotspotId);
            if (stillEditing) clearLink();
            if (stillEditing) ui.useDrawingInspector();
        });
    }


    private void unresolvedPin(ClientEditorOverlays.Pinned pin, CartographyEditorForms.FormKey key) {
        if (pin.status() == ClientEditorOverlays.Status.ABSENT) ui.fields().bind(key, null, ui.cartographyRevision());
        else pinStatus(pin);
    }

    private void pinStatus(ClientEditorOverlays.Pinned pin) {
        String key = pin.status() == ClientEditorOverlays.Status.FAILED
            ? "screen.veiled.cartography.load_failed" : "screen.veiled.map.loading";
        ui.caption(Component.translatable(key).getString());
    }

    private static boolean finiteRange(String value, double minimum, double maximum) {
        try {
            double number = Double.parseDouble(value);
            return Double.isFinite(number) && number >= minimum && number <= maximum;
        } catch (NumberFormatException failure) { return false; }
    }
}
