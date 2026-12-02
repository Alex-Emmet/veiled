package net.methanium.veiled.client.screen.cartography.workspace;
import net.methanium.veiled.client.screen.cartography.support.CartographyLinksScreen;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.editor.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec.InboundLink;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import java.util.function.Consumer;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.chat.Component;

final class CartographyPageRemoval {
    private final MapCanvasEditorScreen screen;
    private final Consumer<String> error;
    private final Runnable refresh;
    private final Consumer<MapEditorAction> commit;
    private final java.util.function.BiConsumer<String, MapEditorAction> confirm;

    CartographyPageRemoval(MapCanvasEditorScreen screen, Consumer<String> error, Runnable refresh,
            Consumer<MapEditorAction> commit, java.util.function.BiConsumer<String, MapEditorAction> confirm) {
        this.screen = screen;
        this.error = error;
        this.refresh = refresh;
        this.commit = commit;
        this.confirm = confirm;
    }
    void removePage(MapPage page) {
        var book = ClientMapEditorState.cartography();
        if (book.basePageId().equals(page.id())) {
            error.accept(Component.translatable("screen.veiled.cartography.remove_base_page_blocked").getString());
            return;
        }
        int incoming = incomingCount(page.id());
        if (incoming < 0) {
            error.accept(Component.translatable(ClientMapEditorState.cartographyLinksFailed()
                ? "screen.veiled.cartography.load_failed" : "screen.veiled.map.loading").getString());
            return;
        }
        if (incoming > 0) {
            error.accept(Component.translatable("screen.veiled.cartography.remove_page_linked", page.displayName()).getString());
            refresh.run();
            return;
        }
        confirm.accept("screen.veiled.cartography.remove_page", new MapEditorAction.RemovePage(page.id()));
    }
    int incomingCount(String pageId) {
        var graph = ClientMapEditorState.cartographyGraph(pageId);
        if (graph == null) return -1;
        return graph.pairs().stream()
            .filter(pair -> !pair.sourcePageId().equals(pageId) && pair.targetPageId().equals(pageId))
            .mapToInt(net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec.LinkPair::count)
            .sum();
    }

    void inspectIncomingLinks(MapPage page) {
        Minecraft.getInstance().gui.setScreen(new CartographyLinksScreen(screen, (pageId, hotspotId) -> {
            if (hotspotId != null) ClientMapEditorState.cartographyFocus().direct(ClientMapEditorState.view(),
                new CartographyIssueTarget(pageId, hotspotId, "hotspots"));
        }, page.displayName()));
    }
    void confirmRedirect(String pageId, String destinationId) {
        var book = ClientMapEditorState.cartography();
        var removed = book.page(pageId); var destination = book.page(destinationId);
        if (removed == null || destination == null || pageId.equals(destinationId)) return;
        var expected = ClientMapEditorState.view();
        ClientMapEditorState.readCartographyInbound(pageId,
            () -> sameDraft(expected) && Minecraft.getInstance().gui.screen() == screen, (rows, failure) -> {
                if (failure == null) confirmInbound(removed, destination, rows, expected);
                else if (!(failure instanceof CancellationException))
                    error.accept(Component.translatable("screen.veiled.cartography.load_failed").getString());
            });
    }

    private static boolean sameDraft(MapEditorView expected) {
        var current = ClientMapEditorState.view();
        return current != null && expected.sessionId().equals(current.sessionId()) && expected.draftRevision() == current.draftRevision();
    }

    private void confirmInbound(MapPage removed, MapPage destination, List<InboundLink> links, MapEditorView expected) {
        var book = ClientMapEditorState.cartography();
        var details = new ArrayList<String>();
        for (var row : links) {
            var source = book.page(row.sourcePageId());
            var link = (MapHotspotAction.OpenPage) row.hotspot().action();
            var focus = new MapPoint(Math.clamp(link.focus().x(), 0, destination.width() - 1),
                Math.clamp(link.focus().y(), 0, destination.height() - 1));
            details.add("• " + source.displayName() + " / " + row.hotspot().label() + " → " + destination.displayName()
                + " at " + (int) focus.x() + ", " + (int) focus.y());
        }
        Component body = Component.translatable("screen.veiled.cartography.redirect_summary", removed.displayName(), destination.displayName(), details.size())
            .copy().append("\n").append(Component.literal(String.join("\n", details)));
        Minecraft.getInstance().gui.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed && sameDraft(expected)) commit.accept(new MapEditorAction.RedirectRemovePage(removed.id(), destination.id()));
            Minecraft.getInstance().gui.setScreen(screen);
        }, Component.translatable("screen.veiled.cartography.redirect_incoming_links"), body) {
            @Override public boolean isPauseScreen() { return false; }
        });
    }
}
