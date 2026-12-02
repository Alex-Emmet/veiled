package net.methanium.veiled.client.screen.cartography.workspace;
import net.methanium.veiled.client.screen.cartography.support.CartographyEditorJobs;
import net.methanium.veiled.client.editor.cartography.ExactCartographyRaster;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;

import net.methanium.veiled.client.editor.*;

import net.methanium.veiled.server.runtime.*;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import net.methanium.veiled.client.editor.CartographyEditClient;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.validation.MapCompilationException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class CartographyGeometryPreviewController {
    private static final String TASK_RESIZE = "resize";
    private static final String TASK_PAGE_WINDOW = "page_window";
    record EditorWorkContext(UUID sessionId, long draftRevision, long cartographyRevision, String pageId) {}
    private record PendingPageWindow(UUID session, long revision, String pageId, MapPageWindow window, int width, int height, MapProjection projection) {}

    private final CartographyEditorJobs jobs;
    private final Screen screen;
    private final Supplier<MapPage> source;
    private final Consumer<String> setError;
    private final Runnable rebuild;
    private final Minecraft minecraft = Minecraft.getInstance();
    private boolean resizeAnalysis;
    private long analysisGeneration;
    private boolean disposed;
    private PendingPageWindow pendingPageWindow;
    private ExactCartographyRaster analysisRaster;

    CartographyGeometryPreviewController(CartographyEditorJobs jobs, Screen screen, Supplier<MapPage> source,
            Consumer<String> setError, Runnable rebuild) {
        this.jobs = jobs;
        this.screen = screen;
        this.source = source;
        this.setError = setError;
        this.rebuild = rebuild;
    }

    static EditorWorkContext captureContext(String pageId) {
        var view = ClientMapEditorState.view();
        return new EditorWorkContext(view.sessionId(), view.draftRevision(), view.cartography().revision(), pageId);
    }

    static boolean stillCurrent(EditorWorkContext expected) {
        var view = ClientMapEditorState.view();
        return view != null
            && view.sessionId().equals(expected.sessionId())
            && view.draftRevision() == expected.draftRevision()
            && view.cartography().revision() == expected.cartographyRevision()
            && (expected.pageId() == null || Objects.equals(ClientMapEditorState.cartographyPage(), expected.pageId()));
    }

    boolean resizeAnalysis() { return resizeAnalysis; }

    void cancel() {
        analysisGeneration++;
        closeRaster();
        jobs.cancel(TASK_RESIZE);
        jobs.cancel(TASK_PAGE_WINDOW);
        resizeAnalysis = false;
    }

    void dispose() {
        disposed = true;
        cancel();
        pendingPageWindow = null;
    }

    MapPageWindow applyPendingPageWindow() {
        var view = ClientMapEditorState.view();
        if (pendingPageWindow != null && !view.sessionId().equals(pendingPageWindow.session())) pendingPageWindow = null;
        if (pendingPageWindow == null || view.draftRevision() <= pendingPageWindow.revision() || CartographyEditClient.pending()) return null;
        var pending = pendingPageWindow;
        pendingPageWindow = null;
        var page = ClientMapEditorState.cartography().page(pending.pageId());
        var currentPage = source.get();
        return page != null && page.width() == pending.width() && page.height() == pending.height()
            && page.projection().equals(pending.projection()) && currentPage != null && page.id().equals(currentPage.id())
            ? pending.window() : null;
    }

    void confirmPageWindow(MapPageWindow window, boolean discardOutside, CartographyInspectorFields.Binding form) {
        if (resizeAnalysis) return;
        var page = source.get();
        var action = new MapEditorAction.EditPageWindow(page.id(), window, discardOutside);
        EditorWorkContext context = captureContext(page.id());
        analyze(TASK_PAGE_WINDOW, context, (original, pixels) -> {
            var changed = CartographyEdits.editWindow(original, action);
            var next = changed.page(page.id());
            var paint = pixels.countWindow(window);
            var before = original.page(page.id());
            int removedLabels = before.drawing().elements().size() - next.drawing().elements().size();
            int removedHotspots = before.hotspots().size() - next.hotspots().size();
            return Component.translatable("screen.veiled.cartography.page_area_summary", page.width(), page.height(), next.width(), next.height(),
                paint.before() - paint.after(), removedLabels, removedHotspots);
        }, (summary, failure) -> {
            if (!finishAnalysis(context)) return;
            if (failure != null) {
                setError.accept(failure instanceof java.util.concurrent.RejectedExecutionException
                    ? Component.translatable("screen.veiled.cartography.worker_busy").getString()
                    : failure instanceof net.methanium.veiled.map.persistence.MapStorageException storage ? storageMessage(storage)
                    : failure instanceof MapCompilationException compilation ? Component.translatable(compilation.issues().getFirst().translationKey(), compilation.issues().getFirst().arguments().toArray()).getString()
                    : failure instanceof IllegalArgumentException ? failure.getMessage() : Component.translatable("screen.veiled.cartography.resize_analysis_failed").getString());
                return;
            }
            showPageWindowConfirmation(action, summary, context, form);
        });
    }

    private boolean finishAnalysis(EditorWorkContext context) {
        resizeAnalysis = false;
        return stillCurrent(context) && minecraft.gui.screen() == screen;
    }

    private void showPageWindowConfirmation(
            MapEditorAction.EditPageWindow action,
            Component summary,
            EditorWorkContext context,
            CartographyInspectorFields.Binding form
    ) {
        minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            if (disposed) return;
            if (confirmed && stillCurrent(context)) {
                var oldPage = ClientMapEditorState.cartography().page(action.pageId());
                var old = oldPage.projection(); var window = action.window();
                var expected = new MapProjection(old.originX(), old.originZ(), old.offsetX() - window.left(), old.offsetY() - window.top(),
                    old.scaleX(), old.scaleY(), old.shearX(), old.shearY());
                if (form.apply(action, () -> {})) pendingPageWindow = new PendingPageWindow(context.sessionId(),
                    context.draftRevision(), action.pageId(), window, window.width(), window.height(), expected);
            }
            else if (confirmed) setError.accept(Component.translatable("screen.veiled.cartography.page_area_conflict").getString());
            minecraft.gui.setScreen(screen);
            if (!confirmed) rebuild.run();
        }, Component.translatable("screen.veiled.cartography.edit_page_area"), summary) {
            @Override public boolean isPauseScreen() { return false; }
        });
    }

    void confirmResize(MapEditorAction.SetPageDimensions.Mode mode, CartographyInspectorFields.Binding form) {
        if (resizeAnalysis) return;
        var page = source.get();
        var action = new MapEditorAction.SetPageDimensions(page.id(),
            form.number("screen.veiled.cartography.page_width"),
            form.number("screen.veiled.cartography.page_height"), mode);
        EditorWorkContext context = captureContext(page.id());
        analyze(TASK_RESIZE, context, (original, pixels) -> {
            var resized = CartographyEdits.resize(original, action).page(page.id());
            var before = original.page(page.id());
            double sx = mode == MapEditorAction.SetPageDimensions.Mode.RESAMPLE ? resized.width() / (double) before.width() : 1;
            double sy = mode == MapEditorAction.SetPageDimensions.Mode.RESAMPLE ? resized.height() / (double) before.height() : 1;
            var paint = mode == MapEditorAction.SetPageDimensions.Mode.PRESERVE
                ? pixels.countWindow(new MapPageWindow(0, 0, before.width(), before.height()))
                : pixels.countResized(resized.width(), resized.height(), sx, sy);
            return Component.translatable("screen.veiled.cartography.resize_summary", page.width(), page.height(), resized.width(), resized.height(),
                paint.before(), mode == MapEditorAction.SetPageDimensions.Mode.PRESERVE ? paint.before() : paint.after(),
                before.drawing().elements().size(), resized.drawing().elements().size(), before.hotspots().size(), resized.hotspots().size());
        }, (summary, failure) -> {
            if (!finishAnalysis(context)) return;
            if (failure != null) {
                setError.accept(failure instanceof java.util.concurrent.RejectedExecutionException
                    ? Component.translatable("screen.veiled.cartography.worker_busy").getString()
                    : failure instanceof IllegalArgumentException cause && cause.getMessage() != null
                    ? cause.getMessage() : Component.translatable("screen.veiled.cartography.resize_analysis_failed").getString());
                return;
            }
            minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
                if (disposed) return;
                if (confirmed && stillCurrent(context)) form.apply(action, () -> {});
                else if (confirmed) setError.accept(Component.translatable("screen.veiled.cartography.page_area_conflict").getString());
                minecraft.gui.setScreen(screen);
            }, Component.translatable(mode == MapEditorAction.SetPageDimensions.Mode.CROP ? "screen.veiled.cartography.crop" : "screen.veiled.cartography.resample"), summary) {
                @Override public boolean isPauseScreen() { return false; }
            });
        });
    }
    private void analyze(String task, EditorWorkContext context, BiFunction<CartographyDefinition, PixelLayer, Component> read,
            BiConsumer<Component, Throwable> complete) {
        resizeAnalysis = true;
        long generation = ++analysisGeneration;
        java.util.function.BooleanSupplier current = () -> generation == analysisGeneration && stillCurrent(context);
        ClientMapEditorState.readExactCartographyGeometry(context.pageId(), current, (geometry, geometryFailure) -> {
            if (generation != analysisGeneration || failedRead(geometryFailure)) return;
            ClientMapEditorState.readExactCartographyRaster(context.pageId(), current, (raster, failure) -> {
                if (generation != analysisGeneration) {
                    if (raster != null) raster.close();
                    return;
                }
                if (failedRead(failure)) return;
                analysisRaster = raster;
                jobs.submit(task, () -> raster.read(pixels -> read.apply(geometry, pixels)), (result, problem) -> {
                    if (generation != analysisGeneration) return;
                    closeRaster();
                    complete.accept(result, problem);
                });
            });
        });
    }

    private boolean failedRead(Throwable failure) {
        if (failure == null) return false;
        resizeAnalysis = false;
        if (!(failure instanceof java.util.concurrent.CancellationException)) {
            setError.accept(Component.translatable("screen.veiled.cartography.load_failed").getString());
        }
        return true;
    }

    private void closeRaster() {
        if (analysisRaster == null) return;
        analysisRaster.close();
        analysisRaster = null;
    }

    private static String storageMessage(net.methanium.veiled.map.persistence.MapStorageException failure) {
        var view = net.methanium.veiled.network.ActionFailureProjector.project(failure);
        return Component.translatable(view.messageKey(), view.arguments().toArray()).getString();
    }

}
