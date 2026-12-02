package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;

import java.util.HashSet;
import java.util.Set;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries;
import net.minecraft.network.chat.Component;

final class CartographySettingsInspector {
    private final SettingsInspectorContext ui;
    private boolean showPaint = true;
    private boolean showLabels = true;
    private boolean showLinks = true;
    private boolean lockPaint;
    private boolean lockLabels;
    private boolean lockLinks;
    private boolean showReferences;
    private boolean showGroups;
    private int categoryOffset;
    private long categoriesGeneration;
    private final Set<String> hiddenLabelCategories = new HashSet<>();

    CartographySettingsInspector(SettingsInspectorContext ui) { this.ui = ui; }

    void build() {
        CartographyDefinition book = ui.definition();
        ui.caption(Component.translatable("screen.veiled.cartography.global_settings").getString());
        ui.action("screen.veiled.cartography.preview_player", ui::previewAtPlayer);
        ui.action("screen.veiled.cartography.preview_choose_position", ui::selectPreviewPosition);
        ui.action(showReferences ? "screen.veiled.cartography.references_on" : "screen.veiled.cartography.references_off",
            () -> { showReferences = !showReferences; ui.rebuild(); });
        ui.action("screen.veiled.cartography.editor_groups", () -> { showGroups = !showGroups; ui.rebuild(); });
        if (showGroups) {
            ui.action("screen.veiled.cartography.paint_" + (showPaint ? "visible" : "hidden"), () -> {
                showPaint = !showPaint; ui.cancelGesture(); ui.rebuild();
            });
            ui.action("screen.veiled.cartography.paint_" + (lockPaint ? "locked" : "editable"), () -> {
                lockPaint = !lockPaint; ui.cancelGesture(); ui.rebuild();
            });
            ui.action("screen.veiled.cartography.labels_" + (showLabels ? "visible" : "hidden"), () -> {
                showLabels = !showLabels; ui.clearSelection(); ui.rebuild();
            });
            ui.action("screen.veiled.cartography.labels_" + (lockLabels ? "locked" : "editable"), () -> {
                lockLabels = !lockLabels; ui.clearSelection(); ui.rebuild();
            });
            ui.action("screen.veiled.cartography.links_" + (showLinks ? "visible" : "hidden"), () -> {
                showLinks = !showLinks; ui.clearSelection(); ui.rebuild();
            });
            ui.action("screen.veiled.cartography.links_" + (lockLinks ? "locked" : "editable"), () -> {
                lockLinks = !lockLinks; ui.clearSelection(); ui.rebuild();
            });
            buildCategories();

        }
        ui.action("screen.veiled.cartography.link_graph", ui::openLinkGraph);
        for (var issue : ui.issues()) if (issue.category().equals("cartography")) {
            ui.actionLiteral(Component.translatable("validation.veiled." + issue.code(), issue.arguments().toArray()).getString(),
                () -> ui.focusIssue(issue));
        }
        ui.action(book.automaticPageSelection() ? "screen.veiled.cartography.auto_on" : "screen.veiled.cartography.auto_off",
            () -> ui.submit(new MapEditorAction.SetMapSettings(!book.automaticPageSelection(), book.fallback())));
        ui.action(book.fallback() == CartographyDefinition.PageFallback.BASE_PAGE
                ? "screen.veiled.cartography.fallback_base" : "screen.veiled.cartography.fallback_last",
            () -> ui.submit(new MapEditorAction.SetMapSettings(book.automaticPageSelection(),
                book.fallback() == CartographyDefinition.PageFallback.BASE_PAGE
                    ? CartographyDefinition.PageFallback.LAST_OPENED : CartographyDefinition.PageFallback.BASE_PAGE)));
        ui.action("screen.veiled.cartography.set_base", () -> ui.submit(new MapEditorAction.SetBasePage(ui.page().id())));
        ui.action("screen.veiled.cartography.disable",
            () -> ui.confirmAction("screen.veiled.cartography.disable", new MapEditorAction.DisableMap()));
    }

    boolean categoriesChanged() {
        long current = ClientMapEditorState.cartographyCategoryGeneration();
        if (categoriesGeneration == current) return false;
        categoriesGeneration = current;
        return showGroups;
    }

    private void buildCategories() {
        var categories = ClientMapEditorState.cartographyCategories(ui.page().id(), categoryOffset);
        if (categories == null) {
            ui.caption(Component.translatable(ClientMapEditorState.cartographyCategoriesFailed()
                ? "screen.veiled.cartography.load_failed" : "screen.veiled.map.loading").getString());
            return;
        }
        if (categories.offset() > 0) ui.action("gui.veiled.previous", () -> {
            categoryOffset = Math.max(0, categories.offset() - EditorCartographyQueries.CATEGORY_ROWS);
            ui.rebuild();
        });
        for (String category : categories.values()) {
            ui.actionLiteral(Component.translatable("screen.veiled.cartography.category_"
                    + (hiddenLabelCategories.contains(category) ? "hidden" : "visible"), category).getString(), () -> {
                if (!hiddenLabelCategories.add(category)) hiddenLabelCategories.remove(category);
                ui.clearSelection();
                ui.rebuild();
            });
        }
        int next = categories.offset() + categories.values().size();
        if (next < categories.total()) ui.action("gui.veiled.next", () -> {
            categoryOffset = next;
            ui.rebuild();
        });
    }

    boolean showPaint() { return showPaint; }
    boolean showLabels() { return showLabels; }
    boolean showLinks() { return showLinks; }
    boolean lockPaint() { return lockPaint; }
    boolean lockLabels() { return lockLabels; }
    boolean lockLinks() { return lockLinks; }
    boolean showReferences() { return showReferences; }
    Set<String> hiddenLabelCategories() { return Set.copyOf(hiddenLabelCategories); }
}
