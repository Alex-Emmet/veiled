package net.methanium.veiled.map.authoring;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.server.runtime.VeiledPermissions;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import net.methanium.veiled.map.authoring.MapEditorDocument.CartographyChange;
import net.methanium.veiled.map.authoring.MapEditorDocument.CartographyInput;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

final class MapEditorCartographyCommands {
    private final MapEditorService owner;
    private final EditorRuntimeRegistry editorWorlds;
    MapEditorCartographyCommands(MapEditorService owner) {
        this.owner = owner;
        this.editorWorlds = owner.editorWorlds;
    }
    void clearCorner(UUID actor) { cartographyCorners.remove(actor); }

    @FunctionalInterface
    interface Edit {
        CartographyDefinition apply(CartographyDefinition source, Runnable checkpoint);
    }

    record CapturedEdit(Edit operation, WorldBrushController.Finish brush) {}

    @FunctionalInterface
    private interface CartographyAdoption {
        boolean commit(MapEditorDocument document, MapEditorDocument.CartographyInput input, String author);
    }

    private record PendingCartography(MapEditorSession session, MapEditorDocument.CartographyInput input,
            CapturedEdit edit, String author,
            WorldIoExecutor.CancellableSubmission<CartographyAdoption> work) {}

    private final Map<MapEditorWorkspace, PendingCartography> pendingCartography = new HashMap<>();

    CompletableFuture<MapEditorService.CartographyCommit> submit(ServerPlayer admin, MapEditorSession current,
            MapEditorAction action, WorldIoExecutor worker) {
        current.workspace().requireEditable();
        editorWorlds.requireCurrent(admin);
        if (pendingCartography.containsKey(current.workspace()))
            throw VeiledOperationException.translated("screen.veiled.cartography.worker_busy");

        var document = current.document();
        var input = document.captureCartography();
        CapturedEdit edit;
        MapEditorDocument.HistoryMove historyMove;
        Function<Runnable, CartographyAdoption> calculate;
        if (action instanceof MapEditorAction.HistoryEdit history) {
            var move = document.captureHistoryMove(history);
            if (move == null) {
                var message = history instanceof MapEditorAction.Undo || history instanceof MapEditorAction.UndoCartography
                    ? "error.veiled.map.nothing_to_undo" : "error.veiled.map.nothing_to_redo";
                throw VeiledOperationException.translated(message);
            }
            edit = null;
            historyMove = move;
            calculate = checkpoint -> {
                var change = move.calculate(input, checkpoint);
                return (target, captured, author) -> target.commitHistory(captured, change);
            };
        } else {
            edit = capture(admin, current, action, input.current().cartography());
            historyMove = null;
            var operation = edit.operation();
            calculate = checkpoint -> {
                var change = MapEditorCartographyCommands.calculate(input, operation, checkpoint);
                return (target, captured, author) -> {
                    if (change == null) return false;
                    target.commitCartography(captured, change, author);
                    return true;
                };
            };
        }

        var server = admin.level().getServer();
        var author = admin.getName().getString();
        var cancelled = new AtomicBoolean();
        var backing = document.retainCartographyWork(historyMove);
        var work = worker.submitCancellable(() -> calculate.apply(() -> {
            if (cancelled.get()) throw new CancellationException();
            checkInterrupted();
        }), () -> cancelled.set(true));
        document.releaseCartographyAfter(backing, work.workerFinished());
        if (!work.admitted()) {
            failed(admin, edit);
            throw VeiledOperationException.translated("screen.veiled.cartography.worker_busy");
        }

        var pending = new PendingCartography(current, input, edit, author, work);
        pendingCartography.put(current.workspace(), pending);
        return work.workerFinished().thenCompose(ignored -> work.completion())
            .handleAsync((change, failure) -> {
                synchronized (owner) {
                    return adopt(admin, pending, change, failure);
                }
            }, server);
    }

    private MapEditorService.CartographyCommit adopt(ServerPlayer admin, PendingCartography pending,
            CartographyAdoption adoption, Throwable failure) {
        var session = pending.session();
        var workspace = session.workspace();
        var document = session.document();
        var server = admin.level().getServer();

        boolean changed;
        try {
            if (!pendingCartography.remove(workspace, pending) || server.getPlayerList().getPlayer(admin.getUUID()) != admin
                    || !owner.ownsSession(session) || !VeiledPermissions.canAdminister(admin.createCommandSourceStack())
                    || !document.owns(pending.input()) || !canFinish(admin, pending.edit())) {
                throw VeiledOperationException.translated("error.veiled.map.editor_action_stale");
            }
            editorWorlds.requireCurrent(admin);
            workspace.requireEditable();
            if (failure != null) throw new CompletionException(failure);
            changed = adoption.commit(document, pending.input(), pending.author());
        } catch (RuntimeException rejected) {
            failed(admin, pending.edit());
            throw rejected;
        }

        return new MapEditorService.CartographyCommit(document.draftRevision(), () -> {
            try {
                finish(admin, pending.edit());
            } finally {
                if (changed) owner.publishWorkspaceChanged(workspace);
            }
        });
    }

    void cancel(MapEditorSession session) {
        var pending = pendingCartography.get(session.workspace());
        if (pending != null && pending.session() == session) pending.work().cancel();
    }

    static boolean requiresWork(MapEditorAction action) {
        return switch (action) {
            case MapEditorAction.CartographyEdit ignored -> true;
            case MapEditorAction.HistoryEdit ignored -> true;
            case MapEditorAction.CaptureMapCorner corner -> !corner.first();
            case MapEditorAction.ControlWorldBrush brush -> switch (brush.command()) {
                case FINISH, CLOSE -> true;
                default -> false;
            };
            default -> false;
        };
    }

    void apply(ServerPlayer admin, MapEditorSession current, MapEditorAction action) {
        editorWorlds.requireCurrent(admin);
        current.workspace().requireEditable();
        switch (action) {
            case MapEditorAction.StartWorldBrush value -> owner.worldBrush.start(admin, current, value);
            case MapEditorAction.ControlWorldBrush value when !requiresWork(value) ->
                owner.worldBrush.control(admin, current, value.command());
            case MapEditorAction.CaptureMapCorner value when value.first() -> captureMapCorner(admin, current, value);
            default -> {
                var document = current.document();
                var input = document.captureCartography();
                var edit = capture(admin, current, action, input.current().cartography());
                try {
                    var change = calculate(input, edit.operation(), MapEditorCartographyCommands::checkInterrupted);
                    if (change != null) document.commitCartography(input, change, admin.getName().getString());
                    finish(admin, edit);
                    if (change != null) owner.publishWorkspaceChanged(current.workspace());
                } catch (RuntimeException failure) {
                    failed(admin, edit);
                    throw failure;
                }
            }
        }
    }

    CapturedEdit capture(ServerPlayer admin, MapEditorSession current, MapEditorAction action, CartographyDefinition source) {
        return switch (action) {
            case MapEditorAction.CreateMap ignored -> {
                var page = new MapPage("base", Component.translatable("screen.veiled.map.base").getString(), 512, 512,
                    new MapProjection(admin.getX(), admin.getZ(), 256, 256, 1, 1), MapDrawing.empty(), List.of(), List.of());
                yield new CapturedEdit((book, checkpoint) -> {
                    if (book != null) throw CartographyValidator.invalid("settings");
                    return new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page));
                }, null);
            }
            case MapEditorAction.PaintMapTerrain value -> {
                var page = CartographyEdits.requirePage(requireBook(source), value.pageId());
                var spans = owner.terrainPainter.paintSurface((net.minecraft.server.level.ServerLevel) admin.level(), page, value.coverage());
                yield captureAction(new MapEditorAction.PaintMapPixels(value.pageId(), spans));
            }
            case MapEditorAction.ControlWorldBrush value -> {
                var brush = owner.worldBrush.captureFinish(admin, current, value.command());
                var paint = brush.paint();
                yield new CapturedEdit((book, checkpoint) -> paint.spans().isEmpty() ? book : applyEdit(book, paint, checkpoint), brush);
            }
            case MapEditorAction.CaptureMapCorner value -> {
                var region = captureMapCorner(admin, current, value);
                yield new CapturedEdit((book, checkpoint) -> editPage(requireBook(book), value.pageId(), page -> {
                    var regions = CartographyRows.freeze(page.worldRegions());
                    return CartographyEdits.regions(page, regions.edit(regions.size(), region));
                }), null);
            }
            case MapEditorAction.CartographyEdit edit -> captureAction(edit);
            default -> throw new IllegalArgumentException("Not a cartography edit");
        };
    }

    private static CapturedEdit captureAction(MapEditorAction.CartographyEdit action) {
        return new CapturedEdit((book, checkpoint) -> applyEdit(book, action, checkpoint), null);
    }

    boolean canFinish(ServerPlayer admin, CapturedEdit edit) {
        return edit == null || edit.brush() == null || owner.worldBrush.owns(admin, edit.brush());
    }

    void finish(ServerPlayer admin, CapturedEdit edit) {
        if (edit != null && edit.brush() != null) owner.worldBrush.finish(admin, edit.brush());
    }

    void failed(ServerPlayer admin, CapturedEdit edit) {
        if (edit != null && edit.brush() != null) owner.worldBrush.fail(admin, edit.brush());
    }

    static CartographyChange calculate(CartographyInput input, Edit edit, Runnable checkpoint) {
        checkpoint.run();
        var source = input.current().cartography();
        var result = edit.apply(source, checkpoint);
        if (source != null && result != null) CartographyValidator.requireValidMutation(source, result, checkpoint);
        checkpoint.run();
        if (java.util.Objects.equals(source, result)) return null;

        HistorySizes.cartography(source);
        HistorySizes.cartography(result);
        var cleanBook = input.clean().cartography();
        if (java.util.Objects.equals(result, cleanBook)) result = cleanBook;
        return new CartographyChange(input.current().withCartography(result), result != cleanBook);
    }

    static void checkInterrupted() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    private static CartographyDefinition applyEdit(CartographyDefinition book, MapEditorAction.CartographyEdit action,
            Runnable checkpoint) {
        if (action instanceof MapEditorAction.DisableMap) return null;
        var source = requireBook(book);
        return switch (action) {
            case MapEditorAction.SetPageDimensions value -> CartographyEdits.resize(source, value);
            case MapEditorAction.EditPageWindow value -> CartographyEdits.editWindow(source, value);
            case MapEditorAction.AddPage value -> {
                var next = CartographyEdits.addPage(source, value.pageId(), value.displayName());
                yield value.projection() == null ? next : CartographyEdits.replacePage(next, new MapPage(value.pageId(), value.displayName(), value.width(), value.height(),
                    value.projection(), MapDrawing.empty(), List.of(), List.of()));
            }
            case MapEditorAction.RemovePage value -> CartographyEdits.removePage(source, value.pageId());
            case MapEditorAction.RedirectRemovePage value -> CartographyEdits.redirectAndRemovePage(source, value.pageId(), value.destinationPageId());
            case MapEditorAction.MoveMapPage value -> CartographyEdits.movePage(source, value.pageId(), value.index());
            case MapEditorAction.DuplicateMapPage value -> CartographyEdits.duplicatePage(source, value.sourcePageId(), value.pageId(), value.name());
            case MapEditorAction.RenamePage value -> editPage(source, value.pageId(), page -> CartographyEdits.rename(page, value.name()));
            case MapEditorAction.SetBasePage value -> new CartographyDefinition(
                value.pageId(), source.automaticPageSelection(), source.fallback(), source.pages(), source.palette());
            case MapEditorAction.SetMapSettings value -> new CartographyDefinition(
                source.basePageId(), value.automaticSelection(), value.fallback(), source.pages(), source.palette());
            case MapEditorAction.SetMapPalette value -> new CartographyDefinition(
                source.basePageId(), source.automaticPageSelection(), source.fallback(), source.pages(), value.colors());
            case MapEditorAction.SetPageProjection value -> editPage(source, value.pageId(), page -> CartographyEdits.projection(page, value.projection()));
            case MapEditorAction.AddMapElement value -> editPage(source, value.pageId(), page -> CartographyEdits.editElement(page, value.element().id(), value.element(), false));
            case MapEditorAction.PaintMapPixels value -> editPage(source, value.pageId(), page -> CartographyEdits.drawing(page,
                new MapDrawing(page.drawing().pixels().paint(value.spans(), page.width(), page.height(), checkpoint), page.drawing().elements())));
            case MapEditorAction.ReplaceMapElement value -> editPage(source, value.pageId(), page -> CartographyEdits.editElement(page, value.element().id(), value.element(), true));
            case MapEditorAction.RemoveMapElement value -> editPage(source, value.pageId(), page -> CartographyEdits.editElement(page, value.elementId(), null, true));
            case MapEditorAction.AddMapHotspot value -> editPage(source, value.pageId(), page -> CartographyEdits.editHotspot(page, value.hotspot().id(), value.hotspot(), false));
            case MapEditorAction.AddReciprocalMapHotspot value -> {
                if (!(value.hotspot().action() instanceof MapHotspotAction.OpenPage actionLink)
                        || !(value.reverse().action() instanceof MapHotspotAction.OpenPage reverse)
                        || !value.pageId().equals(reverse.pageId())) throw CartographyValidator.invalid("action");
                var sourcePage = CartographyEdits.requirePage(source, value.pageId());
                var withForwardLink = CartographyEdits.replacePage(source,
                    CartographyEdits.editHotspot(sourcePage, value.hotspot().id(), value.hotspot(), false));
                yield CartographyEdits.replacePage(withForwardLink, CartographyEdits.editHotspot(
                    CartographyEdits.requirePage(withForwardLink, actionLink.pageId()), value.reverse().id(), value.reverse(), false));
            }
            case MapEditorAction.ReplaceMapHotspot value -> editPage(source, value.pageId(), page -> CartographyEdits.editHotspot(page, value.hotspot().id(), value.hotspot(), true));
            case MapEditorAction.RemoveMapHotspot value -> editPage(source, value.pageId(), page -> CartographyEdits.editHotspot(page, value.hotspotId(), null, true));
            case MapEditorAction.SetPageWorldRegions value -> editPage(source, value.pageId(),
                page -> CartographyEdits.regions(page, value.regions()));
            case MapEditorAction.PutMapWorldRegion value -> editPage(source, value.pageId(),
                page -> CartographyEdits.putRegion(page, value.region()));
            case MapEditorAction.RemoveMapWorldRegion value -> editPage(source, value.pageId(),
                page -> CartographyEdits.removeRegion(page, value.regionId()));
            case MapEditorAction.CopyMapDrawing value -> {
                var drawing = CartographyEdits.requirePage(source, value.sourcePageId()).drawing();
                yield editPage(source, value.pageId(), page -> CartographyEdits.drawing(page,
                    new MapDrawing(drawing.pixels(), drawing.elements().stream().map(CartographyEdits::copy).toList())));
            }
            default -> throw new IllegalArgumentException("Uncaptured cartography edit");
        };
    }

    private record CapturedCorner(UUID sessionId, String pageId, String regionId, net.minecraft.core.BlockPos position) {}
    private final Map<UUID, CapturedCorner> cartographyCorners = new HashMap<>();

    private MapWorldRegion captureMapCorner(ServerPlayer admin, MapEditorSession current, MapEditorAction.CaptureMapCorner action) {
        var book = current.document().draft().cartography();
        if (book == null || !CartographyValidator.validId(action.regionId())) throw CartographyValidator.invalid("region");
        CartographyEdits.requirePage(book, action.pageId());
        if (action.first()) {
            cartographyCorners.put(admin.getUUID(), new CapturedCorner(current.sessionId(), action.pageId(), action.regionId(), admin.blockPosition()));
            return null;
        }
        var first = cartographyCorners.remove(admin.getUUID());
        if (first == null || !first.sessionId().equals(current.sessionId()) || !first.pageId().equals(action.pageId())
                || !first.regionId().equals(action.regionId())) throw CartographyValidator.invalid("region");
        var a = first.position();
        var b = admin.blockPosition();
        return new MapWorldRegion(action.regionId(), action.name(),
            Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()),
            Math.max(a.getX(), b.getX()) + 1, Math.max(a.getY(), b.getY()) + 1, Math.max(a.getZ(), b.getZ()) + 1, action.priority());
    }

    private static CartographyDefinition editPage(CartographyDefinition book, String pageId, UnaryOperator<MapPage> edit) {
        return CartographyEdits.replacePage(book, edit.apply(CartographyEdits.requirePage(book, pageId)));
    }

    private static CartographyDefinition requireBook(CartographyDefinition book) {
        if (book == null) throw CartographyValidator.invalid("pages");
        return book;
    }
}
