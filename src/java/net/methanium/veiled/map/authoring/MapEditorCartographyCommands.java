package net.methanium.veiled.map.authoring;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
    void apply(ServerPlayer admin, MapEditorSession current, MapEditorAction action) {
        switch (action) {
            case MapEditorAction.StartWorldBrush value -> {
                editorWorlds.requireCurrent(admin); current.workspace().requireEditable();
                owner.worldBrush.start(admin, current, value);
            }
            case MapEditorAction.ControlWorldBrush value -> {
                editorWorlds.requireCurrent(admin); current.workspace().requireEditable();
                owner.worldBrush.control(admin, current, value.command(), paint -> editPage(admin, paint.pageId(), page -> CartographyEdits.drawing(page,
                    new MapDrawing(page.drawing().pixels().paint(paint.spans(), page.width(), page.height()), page.drawing().elements()))));
            }
            case MapEditorAction.CreateMap ignored -> owner.mutate(admin, draft -> {
                editorWorlds.requireCurrent(admin);
                if (draft.cartography() != null) throw CartographyValidator.invalid("settings");
                draft.setCartography(new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE,
                    List.of(new MapPage("base", Component.translatable("screen.veiled.map.base").getString(), 512, 512,
                        new MapProjection(admin.getX(), admin.getZ(), 256, 256, 1, 1), MapDrawing.empty(), List.of(), List.of()))));
            });
            case MapEditorAction.DisableMap ignored -> owner.mutate(admin, draft -> draft.setCartography(null));
            case MapEditorAction.AddPage value -> editCartography(admin, book -> {
                var next = CartographyEdits.addPage(book, value.pageId(), value.displayName());
                return value.projection() == null ? next : CartographyEdits.replacePage(next, new MapPage(value.pageId(), value.displayName(), value.width(), value.height(),
                    value.projection(), MapDrawing.empty(), List.of(), List.of()));
            });
            case MapEditorAction.RemovePage value -> editCartography(admin, book -> CartographyEdits.removePage(book, value.pageId()));
            case MapEditorAction.RedirectRemovePage value -> editCartography(admin,
                book -> CartographyEdits.redirectAndRemovePage(book, value.pageId(), value.destinationPageId()));
            case MapEditorAction.MoveMapPage value -> editCartography(admin, book -> CartographyEdits.movePage(book, value.pageId(), value.index()));
            case MapEditorAction.DuplicateMapPage value -> editCartography(admin, book -> CartographyEdits.duplicatePage(book, value.sourcePageId(), value.pageId(), value.name()));
            case MapEditorAction.RenamePage value -> editPage(admin, value.pageId(), page -> CartographyEdits.rename(page, value.name()));
            case MapEditorAction.SetBasePage value -> editCartography(admin, book -> new CartographyDefinition(
                value.pageId(), book.automaticPageSelection(), book.fallback(), book.pages(), book.palette()));
            case MapEditorAction.SetMapSettings value -> editCartography(admin, book -> new CartographyDefinition(
                book.basePageId(), value.automaticSelection(), value.fallback(), book.pages(), book.palette()));
            case MapEditorAction.SetMapPalette value -> editCartography(admin, book -> new CartographyDefinition(
                book.basePageId(), book.automaticPageSelection(), book.fallback(), book.pages(), value.colors()));
            case MapEditorAction.SetPageProjection value -> editPage(admin, value.pageId(), page -> CartographyEdits.projection(page, value.projection()));
            case MapEditorAction.AddMapElement value -> editPage(admin, value.pageId(), page -> CartographyEdits.editElement(page, value.element().id(), value.element(), false));
            case MapEditorAction.PaintMapPixels value -> editPage(admin, value.pageId(), page -> CartographyEdits.drawing(page,
                new MapDrawing(page.drawing().pixels().paint(value.spans(), page.width(), page.height()), page.drawing().elements())));
            case MapEditorAction.PaintMapTerrain value -> {
                editorWorlds.requireCurrent(admin);
                var level = (net.minecraft.server.level.ServerLevel) admin.level();
                editPage(admin, value.pageId(), page -> {
                    var spans = owner.terrainPainter.paintSurface(level, page, value.coverage());
                    return CartographyEdits.drawing(page, new MapDrawing(
                        page.drawing().pixels().paint(spans, page.width(), page.height()), page.drawing().elements()));
                });
            }
            case MapEditorAction.ReplaceMapElement value -> editPage(admin, value.pageId(), page -> CartographyEdits.editElement(page, value.element().id(), value.element(), true));
            case MapEditorAction.RemoveMapElement value -> editPage(admin, value.pageId(), page -> CartographyEdits.editElement(page, value.elementId(), null, true));
            case MapEditorAction.AddMapHotspot value -> editPage(admin, value.pageId(), page -> CartographyEdits.editHotspot(page, value.hotspot().id(), value.hotspot(), false));
            case MapEditorAction.AddReciprocalMapHotspot value -> editCartography(admin, book -> {
                if (!(value.hotspot().action() instanceof MapHotspotAction.OpenPage actionLink)
                        || !(value.reverse().action() instanceof MapHotspotAction.OpenPage reverse)
                        || !value.pageId().equals(reverse.pageId())) throw CartographyValidator.invalid("action");
                var sourcePage = CartographyEdits.requirePage(book, value.pageId());
                var source = CartographyEdits.replacePage(book,
                    CartographyEdits.editHotspot(sourcePage, value.hotspot().id(), value.hotspot(), false));
                return CartographyEdits.replacePage(source, CartographyEdits.editHotspot(
                    CartographyEdits.requirePage(source, actionLink.pageId()), value.reverse().id(), value.reverse(), false));
            });
            case MapEditorAction.ReplaceMapHotspot value -> editPage(admin, value.pageId(), page -> CartographyEdits.editHotspot(page, value.hotspot().id(), value.hotspot(), true));
            case MapEditorAction.RemoveMapHotspot value -> editPage(admin, value.pageId(), page -> CartographyEdits.editHotspot(page, value.hotspotId(), null, true));
            case MapEditorAction.SetPageWorldRegions value -> editRegions(admin, value.pageId(),
                page -> CartographyEdits.regions(page, value.regions()));
            case MapEditorAction.PutMapWorldRegion value -> editRegions(admin, value.pageId(),
                page -> CartographyEdits.putRegion(page, value.region()));
            case MapEditorAction.RemoveMapWorldRegion value -> editRegions(admin, value.pageId(),
                page -> CartographyEdits.removeRegion(page, value.regionId()));
            case MapEditorAction.CopyMapDrawing value -> editCartography(admin, book -> CartographyEdits.replacePage(book,
                CartographyEdits.drawing(CartographyEdits.requirePage(book, value.pageId()), new MapDrawing(
                    CartographyEdits.requirePage(book, value.sourcePageId()).drawing().pixels(),
                    CartographyEdits.requirePage(book, value.sourcePageId()).drawing().elements().stream().map(CartographyEdits::copy).toList()))));
            case MapEditorAction.CaptureMapCorner value -> captureMapCorner(admin, value);
            default -> throw new IllegalArgumentException("Not a cartography action");
        }
    }

    static CartographyChange transform(CartographyInput input, MapEditorAction action) {
        var source = input.current().cartography();
        if (source == null) throw CartographyValidator.invalid("pages");
        if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
        var result = switch (action) {
            case MapEditorAction.SetPageDimensions value -> CartographyEdits.resize(source, value);
            case MapEditorAction.EditPageWindow value -> CartographyEdits.editWindow(source, value);
            default -> throw new IllegalArgumentException("Not a cartography transform");
        };
        CartographyValidator.requireValidMutation(source, result);
        if (source.equals(result)) return null;
        var replacement = input.current().withCartography(result);
        return new CartographyChange(replacement, !replacement.equals(input.clean()));
    }
    private record CapturedCorner(UUID sessionId, String pageId, String regionId, net.minecraft.core.BlockPos position) {}
    private final Map<UUID, CapturedCorner> cartographyCorners = new HashMap<>();

    void captureMapCorner(ServerPlayer admin, MapEditorAction.CaptureMapCorner action) {
        editorWorlds.requireCurrent(admin);
        var current = owner.session(admin);
        current.workspace().requireEditable();
        var book = current.document().draft().cartography();
        if (book == null || !CartographyValidator.validId(action.regionId())) throw CartographyValidator.invalid("region");
        CartographyEdits.requirePage(book, action.pageId());
        if (action.first()) {
            cartographyCorners.put(admin.getUUID(), new CapturedCorner(current.sessionId(), action.pageId(), action.regionId(), admin.blockPosition()));
            return;
        }
        var first = cartographyCorners.remove(admin.getUUID());
        if (first == null || !first.sessionId().equals(current.sessionId()) || !first.pageId().equals(action.pageId())
                || !first.regionId().equals(action.regionId())) throw CartographyValidator.invalid("region");
        var a = first.position();
        var b = admin.blockPosition();
        var region = new MapWorldRegion(action.regionId(), action.name(),
            Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()),
            Math.max(a.getX(), b.getX()) + 1, Math.max(a.getY(), b.getY()) + 1, Math.max(a.getZ(), b.getZ()) + 1, action.priority());
        editPage(admin, action.pageId(), page -> {
            var regions = CartographyRows.freeze(page.worldRegions());
            return CartographyEdits.regions(page, regions.edit(regions.size(), region));
        });
    }

    private void editRegions(ServerPlayer admin, String pageId, UnaryOperator<MapPage> edit) {
        editorWorlds.requireCurrent(admin);
        editPage(admin, pageId, edit);
    }

    void editPage(ServerPlayer admin, String pageId, UnaryOperator<MapPage> edit) {
        editCartography(admin, book -> CartographyEdits.replacePage(book, edit.apply(CartographyEdits.requirePage(book, pageId))));
    }

    void editCartography(ServerPlayer admin, UnaryOperator<CartographyDefinition> edit) {
        owner.mutate(admin, draft -> {
            if (draft.cartography() == null) throw CartographyValidator.invalid("pages");
            var replacement = edit.apply(draft.cartography());
            owner.session(admin).document().validateCartographyMutation(replacement);
            draft.setCartography(replacement);
        });
    }






}
