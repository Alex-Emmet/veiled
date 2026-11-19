package net.methanium.veiled.client.screen.cartography.workspace;
import net.methanium.veiled.client.screen.cartography.support.CartographyLinksScreen;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.editor.*;

import java.util.ArrayList;
import java.util.List;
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
        if (!incomingLinks(page.id()).isEmpty()) {
            error.accept(Component.translatable("screen.veiled.cartography.remove_page_linked", page.displayName()).getString());
            refresh.run();
            return;
        }
        confirm.accept("screen.veiled.cartography.remove_page", new MapEditorAction.RemovePage(page.id()));
    }
    List<MapHotspot> incomingLinks(String pageId) {
        return ClientMapEditorState.cartography().pages().stream().filter(page -> !page.id().equals(pageId))
            .flatMap(page -> page.hotspots().stream())
            .filter(hotspot -> hotspot.action() instanceof MapHotspotAction.OpenPage link && link.pageId().equals(pageId)).toList();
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
        var details = new ArrayList<String>();
        for (var sourcePage : book.pages()) for (var hotspot : sourcePage.hotspots()) {
            if (!(hotspot.action() instanceof MapHotspotAction.OpenPage link) || !link.pageId().equals(pageId)) continue;
            var focus = new MapPoint(Math.clamp(link.focus().x(), 0, destination.width() - 1),
                Math.clamp(link.focus().y(), 0, destination.height() - 1));
            details.add("• " + sourcePage.displayName() + " / " + hotspot.label() + " → " + destination.displayName()
                + " at " + (int) focus.x() + ", " + (int) focus.y());
        }
        Component body = Component.translatable("screen.veiled.cartography.redirect_summary", removed.displayName(), destination.displayName(), details.size())
            .copy().append("\n").append(Component.literal(String.join("\n", details)));
        Minecraft.getInstance().gui.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) commit.accept(new MapEditorAction.RedirectRemovePage(pageId, destinationId));
            Minecraft.getInstance().gui.setScreen(screen);
        }, Component.translatable("screen.veiled.cartography.redirect_incoming_links"), body) {
            @Override public boolean isPauseScreen() { return false; }
        });
    }
}
