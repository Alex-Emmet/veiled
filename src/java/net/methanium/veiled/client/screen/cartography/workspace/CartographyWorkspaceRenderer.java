package net.methanium.veiled.client.screen.cartography.workspace;
import net.methanium.veiled.client.screen.cartography.support.CartographyWorkspaceLayout;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;

import net.methanium.veiled.client.editor.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.client.editor.CartographyEditClient;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

final class CartographyWorkspaceRenderer {
    record Frame(int width, int height, CartographyWorkspaceLayout layout, boolean configured, MapPage page, MapPage source,
            MapCanvasTransform transform, UUID editorSession, MapEditorView view, LocalPlayer player,
            net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector inspector, long selectionRevision, long documentRevision,
            boolean showGrid, int gridOpacity, boolean chooseCopy, boolean chooseRedirect, String error,
            boolean selectingPreviewPosition, boolean formConflict, boolean formsDirty, long documentBytes) {}

    private final CartographyCanvasRenderer canvasRenderer;
    private final CartographyPageList pages;
    private final CartographyInspectorWidgets inspectorWidgets;
    private final MapCanvasToolController tools;
    private final CartographyPaintSettings paint;
    private final CartographySettingsInspector settingsInspector;
    private final CartographyPageInspector pageInspector;
    private final CartographyElementInspector elementInspector;
    private final CartographyRegionInspector regionInspector;
    private final CartographyProjectionInspector projectionInspector;

    CartographyWorkspaceRenderer(CartographyCanvasRenderer canvasRenderer, CartographyPageList pages,
            CartographyInspectorWidgets inspectorWidgets, MapCanvasToolController tools, CartographyPaintSettings paint,
            CartographySettingsInspector settingsInspector, CartographyPageInspector pageInspector,
            CartographyElementInspector elementInspector, CartographyRegionInspector regionInspector,
            CartographyProjectionInspector projectionInspector) {
        this.canvasRenderer = canvasRenderer; this.pages = pages; this.inspectorWidgets = inspectorWidgets;
        this.tools = tools; this.paint = paint; this.settingsInspector = settingsInspector; this.pageInspector = pageInspector;
        this.elementInspector = elementInspector; this.regionInspector = regionInspector; this.projectionInspector = projectionInspector;
    }

    void render(GuiGraphicsExtractor graphics, Font font, int mouseX, int mouseY, Frame frame, Runnable renderWidgets) {
        int width = frame.width(), height = frame.height();
        var layout = frame.layout(); boolean configured = frame.configured();
        var page = frame.page(); var source = frame.source(); var transform = frame.transform();
        var editorSession = frame.editorSession(); var view = frame.view(); var player = frame.player();
        var inspector = frame.inspector(); long selectionRevision = frame.selectionRevision(), documentRevision = frame.documentRevision();
        boolean showGrid = frame.showGrid(); int gridOpacity = frame.gridOpacity();
        boolean chooseCopy = frame.chooseCopy(), chooseRedirect = frame.chooseRedirect();
        String error = frame.error(); boolean selectingPreviewPosition = frame.selectingPreviewPosition();
        boolean formConflict = frame.formConflict(), formsDirty = frame.formsDirty(); long documentBytes = frame.documentBytes();
        graphics.fill(0, 0, width, 80, 0xD0181D19);
        graphics.fill(0, height - 24, width, height, 0xD0181D19);
        for (var bounds : new UiRect[] {layout.pages(), layout.inspector()}) if (bounds != null)
            graphics.fill(bounds.left(), bounds.top(), bounds.right(), bounds.bottom(), 0xE01C211D);
        if (configured && page != null && transform != null) {
            var currentPage = page;
            canvasRenderer.render(graphics, font, currentPage, source, transform, layout.canvas(),
                Objects.hash(editorSession, currentPage.id()), view == null ? -1 : view.cartography().revision(),
                player, view, tools, paint, settingsInspector, pageInspector, elementInspector,
                regionInspector, projectionInspector, inspector == net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector.PROJECTION, inspector == net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector.LINK,
                inspector == net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector.LABEL, inspector == net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector.REGIONS, selectionRevision == documentRevision,
                showGrid, gridOpacity, mouseX, mouseY);
        }
        renderWidgets.run();
        if (layout.pages() != null) pages.extract(graphics, font);
        if (view != null && width >= 560) graphics.text(font, font.plainSubstrByWidth(view.displayName(), width - 390), 202, 12, 0xFFDCCDA7, false);
        if (!configured) { graphics.centeredText(font, Component.translatable("screen.veiled.map.no_map"), width / 2, height / 2 - 20, 0xFFFFFFFF); return; }
        if (layout.pages() != null) graphics.text(font, Component.translatable(elementInspector.choosingDestination() ? "screen.veiled.cartography.link_target"
            : chooseCopy ? "screen.veiled.cartography.copy_drawing" : chooseRedirect ? "screen.veiled.cartography.redirect_choose_page" : "screen.veiled.map.pages"),
            layout.pages().left() + 4, layout.pages().top() + 3, 0xFFDCCDA7, false);
        if (layout.inspector() != null) {
            var bounds = layout.inspector(); graphics.enableScissor(bounds.left(), bounds.top() + 18, bounds.right(), bounds.bottom());
            inspectorWidgets.render(graphics, mouseX, mouseY);
            graphics.disableScissor();
            graphics.text(font, Component.translatable("screen.veiled.cartography.properties"), bounds.left() + 6, bounds.top() + 3, 0xFFFFFFFF, false);
        }
        String status = error;
        if (selectingPreviewPosition && status.isEmpty()) status = Component.translatable("screen.veiled.cartography.preview_position_prompt").getString();
        if (status.isEmpty() && formConflict) status = Component.translatable("screen.veiled.cartography.form_conflict").getString();
        if (status.isEmpty() && !ClientMapEditorState.cartographyReady()) status = Component.translatable(ClientMapEditorState.cartographyStatus() == ClientMapEditorState.CartographyStatus.FAILED ? "screen.veiled.cartography.load_failed" : "screen.veiled.map.loading").getString();
        if (status.isEmpty() && (inspector == net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector.LINK || inspector == net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector.LABEL) && selectionRevision != documentRevision) status = Component.translatable("error.veiled.map.editor_action_stale").getString();
        if (status.isEmpty() && page != null) status = font.plainSubstrByWidth(page.displayName(), width / 4) + " | " + Component.translatable("screen.veiled.cartography." + tools.tool.name().toLowerCase(Locale.ROOT)).getString() + " | " + Math.round(transform.scale() * 100) + "%";
        if (error.isEmpty() && inspector == net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector.PROJECTION && page != null && player != null) {
            var projected = page.projection().project(player.getX(), player.getZ());
            status = "%s | X/Z %.1f, %.1f | pixel %.1f, %.1f | %s".formatted(page.displayName(), player.getX(), player.getZ(), projected.x(), projected.y(),
                Component.translatable(CartographyValidator.inside(page, projected) ? "screen.veiled.cartography.position_inside" : "screen.veiled.cartography.position_outside").getString());
        }
        if (page != null && transform != null && layout.canvas().contains(mouseX, mouseY)) {
            var cell = transform.toCanvas(mouseX, mouseY); var world = page.projection().unproject(cell);
            status += " | cell %d,%d | X/Z %.1f,%.1f".formatted((int) Math.floor(cell.x()), (int) Math.floor(cell.y()), world.x(), world.z());
        }
        String syncStatus = "";
        if (view != null) {
            String sync = Component.translatable(view.saving() ? "screen.veiled.cartography.saving" : CartographyEditClient.pending() ? "screen.veiled.cartography.pending" : "screen.veiled.cartography.accepted", documentRevision).getString();
            var saveProgress = net.methanium.veiled.client.editor.EditorSavePresentation.text(ClientMapEditorState.saveProgress());
            if (saveProgress != null) sync = saveProgress.getString();
            syncStatus = sync + " | " + Component.translatable(view.dirty() ? "screen.veiled.cartography.unsaved" : "screen.veiled.cartography.saved").getString();
            if (view.cartography().unpublished()) syncStatus += " | " + Component.translatable("screen.veiled.cartography.unpublished").getString();
            if (formsDirty) syncStatus += " | " + Component.translatable("screen.veiled.cartography.local_input").getString();
            if (!view.editorNames().isEmpty()) syncStatus += " | " + Component.translatable("screen.veiled.cartography.editors_present",
                String.join(", ", view.editorNames())).getString();
            if (documentBytes >= 0) syncStatus += " | " + Component.translatable("screen.veiled.cartography.size_budget",
                documentBytes / 1024, CartographyLimits.DOCUMENT_BYTES / 1024).getString();
        }
        graphics.text(font, font.plainSubstrByWidth(status, width - 12), 6, height - 23, 0xFFDCCDA7, false);
        graphics.text(font, font.plainSubstrByWidth(syncStatus, width - 12), 6, height - 11, 0xFFDCCDA7, false);
    }
}
