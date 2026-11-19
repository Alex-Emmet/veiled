package net.methanium.veiled.client.diagnostics;
import net.methanium.veiled.client.screen.cartography.workspace.MapCanvasEditorScreen;
import net.methanium.veiled.client.screen.cartography.viewer.MapViewerScreen;
import net.methanium.veiled.client.screen.cartography.viewer.PublishedCartographyScreen;
import net.methanium.veiled.client.screen.book.screen.RoleInfoScreen;
import net.methanium.veiled.client.screen.book.screen.BookSurface;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;
import net.methanium.veiled.client.screen.setup.room.PrivateRoomScreen;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;
import net.methanium.veiled.client.screen.setup.room.RoomOptionsScreen;

import net.methanium.veiled.client.screen.recap.MatchRecapScreen;

import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.debug.client.DiagnosticWorkload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

public final class RoomDiagnosticScene {
    private static long revision;
    private static DiagnosticWorkload visibleContent=DiagnosticWorkload.INELIGIBLE;
    private RoomDiagnosticScene() {}
    public static void changed() { revision++; }
    public static long revision() { return revision; }
    public static DiagnosticWorkload classify(Screen screen) {
        if (screen == null) return DiagnosticWorkload.WORLD;
        if (screen instanceof MatchRecapScreen recap) {
            var entry = net.methanium.veiled.client.recap.ClientMatchRecapStore.get(recap.key());
            return entry != null && entry.page == net.methanium.veiled.client.recap.RecapVisitGate.Page.HISTORY
                ? DiagnosticWorkload.MATCH_HISTORY : DiagnosticWorkload.MATCH_SUMMARY;
        }
        if (screen instanceof BookSurface || screen instanceof RoleInfoScreen) return DiagnosticWorkload.ROLE_BOOK;
        var childWorkload = RoomNavigation.childWorkload(screen);
        if (childWorkload != DiagnosticWorkload.OTHER) return childWorkload;
        if (screen instanceof PhotographScreen) return DiagnosticWorkload.PHOTOGRAPH;
        if (screen instanceof ShopScreen) return DiagnosticWorkload.ACTION;
        if (screen instanceof MapViewerScreen || screen instanceof MapCanvasEditorScreen) return DiagnosticWorkload.MAP_PREVIEW;
        if (screen instanceof net.methanium.veiled.client.panorama.PanoramaPreviewScreen) return DiagnosticWorkload.MAP_PREVIEW;
        if (screen instanceof PrivateRoomScreen room) return room.workload();
        if (screen instanceof net.methanium.veiled.client.hosting.HostCatalogueScreen || screen instanceof PublishedCartographyScreen)
            return DiagnosticWorkload.MAP_CATALOGUE;
        if (screen instanceof RoomOptionsScreen) return DiagnosticWorkload.ROOM_OPTIONS;
        if (net.methanium.veiled.client.voice.SvcClientUiAdapter.permitted(screen)) return DiagnosticWorkload.VOICE_SETTINGS;
        if (RoomNavigation.isSetupScreen(screen)) return DiagnosticWorkload.PRIVATE_ROOM;
        return ClientRoomState.view() == null && ClientRoomSession.requiresPresentation()
            ? DiagnosticWorkload.PRIVATE_JOINING : DiagnosticWorkload.OTHER;
    }
    public static boolean stable(Minecraft client) {
        var room = ClientRoomState.view();
        return room != null && ClientRoomSession.phase() == ClientRoomSession.Phase.PRIVATE_ROOM
            && !net.methanium.veiled.client.panorama.ClientPanoramaPresentation.replacing()
            && room.surface() == net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface.PRIVATE_ROOM
            && RoomNavigation.route(client.gui.screen()) == client.gui.screen();
    }
    public static void contentChanged(DiagnosticWorkload content) {
        if(visibleContent==content)return;
        visibleContent=content;changed();
    }
}
