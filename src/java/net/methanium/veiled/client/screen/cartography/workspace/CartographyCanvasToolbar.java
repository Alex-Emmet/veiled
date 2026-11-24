package net.methanium.veiled.client.screen.cartography.workspace;
import net.methanium.veiled.client.screen.cartography.support.CartographyToolbarLayout;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.client.screen.cartography.support.CartographyValidationCache;

import net.methanium.veiled.client.editor.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.screen.cartography.workspace.MapCanvasToolController.Tool;
import net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

final class CartographyCanvasToolbar {
    interface Port {
        <T extends AbstractWidget> T add(T widget);
        Font font();
        void close();
        void commit(MapEditorAction action);
        void save(MapEditorAction action);
        void fit();
        void more();
        void drafts();
        boolean sizeFailed();
        void retrySize();
        Tool selectedTool();
        void selectTool(Tool tool);
        void brushDiameter(int x);
        boolean showPages();
        boolean showInspector();
        Inspector inspector();
        void pages();
        void inspector(Inspector tab);
        CartographyPageList pageList();
        UiRect pageBounds();
        MapPage source();
        boolean choosingDestination();
        String destinationPageId();
        boolean choosingCopy();
        boolean choosingRedirect();
        String deletingPageId();
        void choosePage(String id);
        void rebuildPages();
        void newPage();
    }

    private final Port port;
    private final CartographyValidationCache validation;
    private Button undo, redo, save, saveDraft;

    CartographyCanvasToolbar(CartographyValidationCache validation, Port port) {
        this.validation = validation;
        this.port = port;
    }

    void build(int width, int height, boolean configured, boolean dirty, MapEditorView view) {
        var toolbar = CartographyToolbarLayout.calculate(width, dirty);
        button("gui.veiled.back", toolbar.back(), port::close);
        undo = button("screen.veiled.map_editor.undo", toolbar.undo(), () -> port.commit(new MapEditorAction.UndoCartography()));
        redo = button("screen.veiled.map_editor.redo", toolbar.redo(), () -> port.commit(new MapEditorAction.RedoCartography()));
        if (toolbar.overflow()) button("screen.veiled.cartography.more_actions", toolbar.fitOrMore(), port::more);
        else button("screen.veiled.map.fit", toolbar.fitOrMore(), port::fit);
        saveDraft = button("screen.veiled.cartography.save_draft", toolbar.saveDraft(), () -> port.save(new MapEditorAction.SaveDraft()));
        save = button("screen.veiled.cartography.publish", toolbar.publish(), () -> port.save(new MapEditorAction.Save()));
        if (toolbar.localDrafts() != null) button("screen.veiled.cartography.local_drafts", toolbar.localDrafts(), port::drafts);
        undo.setTooltip(Tooltip.create(Component.translatable("screen.veiled.map_editor.undo")));
        if (ClientMapEditorState.cartographyStatus() == ClientMapEditorState.CartographyStatus.FAILED)
            button("screen.veiled.cartography.retry", width - 100, height - 24, 94, ClientMapEditorState::retryCartography);
        if (port.sizeFailed()) button("screen.veiled.cartography.retry", width - 198, height - 24, 94, port::retrySize);
        if (!configured) {
            button("screen.veiled.cartography.create", width / 2 - 90, height / 2, 180, () -> port.commit(new MapEditorAction.CreateMap()));
            return;
        }
        int toolWidth = Math.min(42, (width - 30) / Tool.values().length), toolX = 6;
        Tool[][] groups = {{Tool.DRAW, Tool.ERASER, Tool.LINE, Tool.OUTLINE, Tool.RECTANGLE, Tool.FILL}, {Tool.SELECT, Tool.TEXT}, {Tool.HOTSPOT, Tool.POLYGON}, {Tool.PAN}};
        for (var group : groups) {
            for (var candidate : group) {
                port.add(new MapToolButton(toolX, toolWidth - 2, candidate, candidate == port.selectedTool(), () -> port.selectTool(candidate)));
                toolX += toolWidth;
            }
            toolX += 6;
        }
        if (width >= 560) port.brushDiameter(toolX + 4);
        int navWidth = (width - 12) / 6;
        button("screen.veiled.map.pages", 6, 56, navWidth - 2, port::pages).active = !port.showPages();
        Inspector[] tabs = {Inspector.PAGE, Inspector.PROJECTION, Inspector.REGIONS, Inspector.SETTINGS, Inspector.WORLD_BRUSH};
        String[] keys = {"page_properties", "calibration_tab", "world_regions", "global_settings", "world_brush_tab"};
        for (int i = 0; i < tabs.length; i++) {
            var tab = tabs[i];
            button("screen.veiled.cartography." + keys[i], 6 + navWidth * (i + 1), 56, navWidth - 2, () -> port.inspector(tab))
                .active = !port.showInspector() || port.showPages() || port.inspector() != tab;
        }
        var book = ClientMapEditorState.cartography();
        if (book == null || port.source() == null) return;
        var pages = port.pageList();
        pages.reorder = port.choosingDestination() || port.choosingCopy() || port.choosingRedirect() ? null : (id, index) -> port.commit(new MapEditorAction.MoveMapPage(id, index));
        if (port.pageBounds() != null) {
            var snapshot = ClientMapEditorState.cartographyReady() ? book : null;
            var result = validation.update(view.sessionId().toString(), view.cartography().revision(), snapshot, () -> {
                var current = ClientMapEditorState.view();
                return current != null && current.sessionId().equals(view.sessionId())
                    && current.cartography().revision() == view.cartography().revision()
                    && ClientMapEditorState.cartographyReady() && ClientMapEditorState.cartography() == book;
            });
            pages.build(port.pageBounds(), port.font(), book,
                port.choosingDestination() ? port.destinationPageId() : port.choosingRedirect() ? port.deletingPageId() : port.source().id(),
                result, port::add, port::choosePage, port::rebuildPages, port::newPage);
        }
    }

    void update(MapEditorView view, boolean editable, boolean dirty, boolean conflicted, boolean gesture) {
        boolean canSave = editable && !dirty && !conflicted && !gesture
            && !ClientMapEditorState.hasPendingMapEditorFields() && !ClientMapEditorState.hasMapEditorFieldConflicts();
        if (undo == null) return;
        undo.active = view.cartography().canUndo() && editable;
        redo.active = view.cartography().canRedo() && editable;
        save.active = canSave; saveDraft.active = canSave;
        undo.setTooltip(Tooltip.create(Component.translatable("screen.veiled.map_editor.undo")));
        Component tooltip = conflicted ? Component.translatable("screen.veiled.cartography.form_conflict")
            : ClientMapEditorState.hasMapEditorFieldConflicts() ? Component.translatable("screen.veiled.cartography.map_editor_conflict")
            : ClientMapEditorState.hasPendingMapEditorFields() ? Component.translatable("screen.veiled.cartography.map_editor_pending")
            : dirty ? Component.translatable("screen.veiled.cartography.apply_before_save")
            : gesture ? Component.translatable("screen.veiled.cartography.finish_gesture_before_save")
            : Component.translatable("screen.veiled.cartography.publish_status", view.issues().stream().filter(issue -> issue.category().equals("cartography")).count());
        save.setTooltip(Tooltip.create(tooltip));
        saveDraft.setTooltip(Tooltip.create(tooltip));
    }

    private Button button(String key, UiRect bounds, Runnable action) {
        return button(key, bounds.left(), bounds.top(), bounds.width(), action);
    }
    private Button button(String key, int x, int y, int width, Runnable action) {
        var button = port.add(Button.builder(Component.translatable(key), ignored -> action.run()).bounds(x, y, Math.max(16, width), 20).build());
        button.setTooltip(Tooltip.create(Component.translatable(key)));
        return button;
    }
}
