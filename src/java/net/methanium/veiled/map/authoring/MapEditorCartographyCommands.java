package net.methanium.veiled.map.authoring;

import net.methanium.veiled.map.authoring.capture.SparseTerrainCoverage;
import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.server.runtime.ServerThreadExecutor;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.server.runtime.VeiledPermissions;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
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

    private record CapturePlan(WorldBrushController.Finish brush, Function<WorldWorkBudget, Edit> advance) {}

    private static final class PendingCartography {
        final ServerPlayer admin;
        final MapEditorSession session;
        final CartographyInput input;
        final RuntimeMap runtime;
        final long geometryRevision;
        final String author;
        final WorldIoExecutor worker;
        final CompletableFuture<MapEditorService.CartographyCommit> result = new CompletableFuture<>();
        final CompletableFuture<Void> retired = new CompletableFuture<>();
        CapturePlan capture;
        WorldBrushController.Finish brush;
        WorldIoExecutor.CancellableSubmission<CartographyAdoption> work;

        PendingCartography(ServerPlayer admin, MapEditorSession session, CartographyInput input, RuntimeMap runtime,
                long geometryRevision, WorldIoExecutor worker) {
            this.admin = admin;
            this.session = session;
            this.input = input;
            this.runtime = runtime;
            this.geometryRevision = geometryRevision;
            author = admin.getName().getString();
            this.worker = worker;
        }
    }

    private final Map<MapEditorWorkspace, PendingCartography> pendingCartography = new LinkedHashMap<>();
    private int firstCapture;

    CompletableFuture<MapEditorService.CartographyCommit> submit(ServerPlayer admin, MapEditorSession current,
            MapEditorAction action, WorldIoExecutor worker) {
        var workspace = current.workspace();
        workspace.requireEditable();
        var runtime = editorWorlds.requireCurrent(admin);
        if (pendingCartography.containsKey(workspace))
            throw VeiledOperationException.translated("screen.veiled.cartography.worker_busy");

        var document = current.document();
        var input = document.captureCartography();
        MapEditorDocument.HistoryMove move = null;
        if (action instanceof MapEditorAction.HistoryEdit history) {
            move = document.captureHistoryMove(history);
            if (move == null) {
                var message = history instanceof MapEditorAction.Undo || history instanceof MapEditorAction.UndoCartography
                    ? "error.veiled.map.nothing_to_undo" : "error.veiled.map.nothing_to_redo";
                throw VeiledOperationException.translated(message);
            }
        }

        long geometry = action instanceof MapEditorAction.PaintMapTerrain ? editorWorlds.geometryRevision(runtime) : -1;
        var pending = new PendingCartography(admin, current, input, runtime, geometry, worker);
        var backing = document.retainCartographyWork(move);
        document.releaseCartographyAfter(backing, pending.retired);
        pendingCartography.put(workspace, pending);
        try {
            if (move != null) {
                startWorker(pending, historyCalculation(input, move));
            } else if (action instanceof MapEditorAction.PaintMapTerrain || action instanceof MapEditorAction.ControlWorldBrush) {
                pending.capture = beginCapture(admin, current, action, input.current().cartography());
                pending.brush = pending.capture.brush();
            } else {
                var edit = capture(admin, current, action, input.current().cartography());
                startWorker(pending, editCalculation(input, edit.operation()));
            }
        } catch (RuntimeException | Error failure) {
            pendingCartography.remove(workspace, pending);
            if (pending.brush != null) owner.worldBrush.fail(admin, pending.brush);
            pending.retired.complete(null);
            throw failure;
        }
        return pending.result.copy();
    }

    private static Function<Runnable, CartographyAdoption> historyCalculation(CartographyInput input, MapEditorDocument.HistoryMove move) {
        return checkpoint -> {
            var change = move.calculate(input, checkpoint);
            return (target, captured, author) -> target.commitHistory(captured, change);
        };
    }

    private static Function<Runnable, CartographyAdoption> editCalculation(CartographyInput input, Edit operation) {
        return checkpoint -> {
            var change = calculate(input, operation, checkpoint);
            return (target, captured, author) -> {
                if (change == null) return false;
                target.commitCartography(captured, change, author);
                return true;
            };
        };
    }

    private void startWorker(PendingCartography pending, Function<Runnable, CartographyAdoption> calculate) {
        var cancelled = new AtomicBoolean();
        var work = pending.worker.submitCancellable(() -> calculate.apply(() -> {
            if (cancelled.get()) throw new CancellationException();
            checkInterrupted();
        }), () -> cancelled.set(true));
        pending.work = work;
        if (!work.admitted()) {
            settle(pending, null, VeiledOperationException.translated("screen.veiled.cartography.worker_busy"));
            return;
        }
        var executor = ServerThreadExecutor.duringShutdown(pending.runtime.level().getServer());
        work.workerFinished().thenCompose(ignored -> work.completion())
            .whenCompleteAsync((change, failure) -> {
                synchronized (owner) {
                    settle(pending, change, failure);
                }
            }, executor);
    }

    void advance(WorldWorkBudget budget) {
        var ordered = List.copyOf(pendingCartography.values());
        if (ordered.isEmpty()) return;
        firstCapture = Math.floorMod(firstCapture, ordered.size());
        for (int i = 0; i < ordered.size() && budget.canProbe(); i++) {
            var pending = ordered.get(firstCapture);
            firstCapture = (firstCapture + 1) % ordered.size();
            if (pending.capture == null) continue;
            try {
                requireCurrent(pending);
                var edit = pending.capture.advance().apply(budget);
                if (edit != null) {
                    pending.capture = null;
                    startWorker(pending, editCalculation(pending.input, edit));
                }
            } catch (RuntimeException failure) {
                settle(pending, null, failure);
            }
        }
    }

    private void requireCurrent(PendingCartography pending) {
        var admin = pending.admin;
        var session = pending.session;
        var workspace = session.workspace();
        var server = pending.runtime.level().getServer();
        if (pendingCartography.get(workspace) != pending || admin.isRemoved()
                || server.getPlayerList().getPlayer(admin.getUUID()) != admin
                || !owner.ownsSession(session) || !VeiledPermissions.canAdminister(admin.createCommandSourceStack())
                || !session.document().owns(pending.input) || workspace.runtime() != pending.runtime
                || editorWorlds.requireCurrent(admin) != pending.runtime
                || pending.geometryRevision >= 0 && editorWorlds.geometryRevision(pending.runtime) != pending.geometryRevision
                || pending.brush != null && !owner.worldBrush.owns(admin, pending.brush)) {
            throw VeiledOperationException.translated("error.veiled.map.editor_action_stale");
        }
        workspace.requireEditable();
    }

    private void settle(PendingCartography pending, CartographyAdoption adoption, Throwable failure) {
        var workspace = pending.session.workspace();
        var document = pending.session.document();
        MapEditorService.CartographyCommit commit = null;
        try {
            if (failure == null) {
                requireCurrent(pending);
                boolean changed = adoption.commit(document, pending.input, pending.author);
                commit = new MapEditorService.CartographyCommit(document.draftRevision(), () -> {
                    try {
                        if (pending.brush != null) owner.worldBrush.finish(pending.admin, pending.brush);
                    } finally {
                        if (changed) owner.publishWorkspaceChanged(workspace);
                    }
                });
            }
        } catch (RuntimeException rejected) {
            failure = rejected;
        } finally {
            pendingCartography.remove(workspace, pending);
            pending.capture = null;
            pending.retired.complete(null);
        }
        if (failure == null) {
            pending.result.complete(commit);
        } else {
            if (pending.brush != null) owner.worldBrush.fail(pending.admin, pending.brush);
            pending.result.completeExceptionally(failure);
        }
    }

    void cancel(MapEditorSession session) {
        var pending = pendingCartography.get(session.workspace());
        if (pending != null && pending.session == session) {
            if (pending.work == null) settle(pending, null, new CancellationException());
            else pending.work.cancel();
        }
    }

    private CapturePlan beginCapture(ServerPlayer admin, MapEditorSession session, MapEditorAction action, CartographyDefinition source) {
        if (action instanceof MapEditorAction.PaintMapTerrain terrain) {
            var page = CartographyEdits.requirePage(requireBook(source), terrain.pageId());
            try {
                var capture = owner.terrainPainter.begin(admin.level(), page, terrain.coverage());
                return new CapturePlan(null, budget -> capture.advance(budget)
                    ? pixelPaint(new MapEditorAction.PaintMapPixels(terrain.pageId(), capture.spans())) : null);
            } catch (SparseTerrainCoverage.BudgetExceeded exceeded) {
                throw VeiledOperationException.translated("screen.veiled.cartography.terrain_sample_limit");
            }
        }
        var brush = owner.worldBrush.captureFinish(admin, session, ((MapEditorAction.ControlWorldBrush) action).command());
        return new CapturePlan(brush, budget -> {
            var stroke = owner.worldBrush.advanceFinish(admin, brush, budget);
            return stroke == null ? null : (book, checkpoint) -> pixelPaint(stroke.paint(checkpoint)).apply(book, checkpoint);
        });
    }

    private static Edit pixelPaint(MapEditorAction.PaintMapPixels paint) {
        return (book, checkpoint) -> paint.spans().isEmpty() ? book : applyEdit(book, paint, checkpoint);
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
                owner.worldBrush.control(admin, current, value.command(), finish -> {
                    var pending = pendingCartography.get(current.workspace());
                    if (pending != null && finish.equals(pending.brush)) cancel(current);
                });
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
            case MapEditorAction.PaintMapTerrain ignored -> finishCapture(admin, current, action, source);
            case MapEditorAction.ControlWorldBrush ignored -> finishCapture(admin, current, action, source);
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

    private CapturedEdit finishCapture(ServerPlayer admin, MapEditorSession session, MapEditorAction action, CartographyDefinition source) {
        var plan = beginCapture(admin, session, action, source);
        var operation = plan.advance().apply(new WorldWorkBudget(() -> 0L, 1, Integer.MAX_VALUE, 1));
        if (operation == null) throw new IllegalStateException("Cartography capture is incomplete");
        return new CapturedEdit(operation, plan.brush());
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
