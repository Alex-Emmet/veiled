package net.methanium.veiled.client.screen;

import java.util.*;
import net.methanium.veiled.client.ClientRoomState;
import net.methanium.veiled.client.ClientRoomSession;
import net.methanium.veiled.debug.client.*;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.methanium.veiled.network.view.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;

public final class RoomNavigation {
    /** Classifies package-owned child screens without routing or constructing a screen. */
    public static net.methanium.veiled.debug.client.DiagnosticWorkload childWorkload(Screen screen) {
        if (screen instanceof LetterReaderScreen || screen instanceof ClosedLetterSelectorScreen)
            return net.methanium.veiled.debug.client.DiagnosticWorkload.LETTERS;
        if (screen instanceof VeiledActionSelectorScreen)
            return net.methanium.veiled.debug.client.DiagnosticWorkload.ACTION;
        return net.methanium.veiled.debug.client.DiagnosticWorkload.OTHER;
    }
    private static boolean locked;
    private static UUID epoch;
    private static PrivateRoomScreen root;
    private enum Access { ROOM, SETUP, SHARING }
    private record Entry(ClientRoomSession.Token owner, UUID epoch, Screen parent, Access access) {}
    private static final Map<Screen, Entry> children = new IdentityHashMap<>();
    private static final Screen joining = new RoomJoiningScreen();
    private static NavigationReason reason = NavigationReason.USER_OPEN;
    private static Screen previousScreen;
    private RoomNavigation() {}
    public static boolean required() {
        return ClientRoomSession.requiresPresentation();
    }
    public static PrivateRoomScreen root() {
        var room = Objects.requireNonNull(ClientRoomState.view());
        if (!room.roomEpoch().equals(epoch)) { epoch = room.roomEpoch(); children.clear(); root = null; }
        if(root==null)root=new PrivateRoomScreen();
        return root;
    }
    public static <T extends Screen> T child(T screen) {
        return child(Minecraft.getInstance().gui.screen(), screen);
    }
    public static <T extends Screen> T child(Screen parent, T screen) {
        var room = ClientRoomState.view();
        if (!required() || room == null) return screen;
        if (!room.roomEpoch().equals(epoch)) { epoch = room.roomEpoch(); children.clear(); root = null; }
        var parentEntry = children.get(parent);
        Access access = screen instanceof net.methanium.veiled.client.hosting.HostControlsScreen ? Access.SHARING
            : isSetupScreen(screen) ? Access.SETUP : parentEntry == null ? Access.ROOM : parentEntry.access();
        children.put(screen, new Entry(ClientRoomSession.token(), room.roomEpoch(), parent, access));
        return screen;
    }
    public static void openChild(Screen screen) { Minecraft.getInstance().gui.setScreen(child(screen)); }
    public static boolean permitted(Screen screen) {
        var entry = children.get(screen);
        var room = ClientRoomState.view();
        if (entry == null || room == null || !entry.owner().equals(ClientRoomSession.token())
                || !entry.epoch().equals(room.roomEpoch())) return false;
        return switch (entry.access()) {
            case ROOM -> true;
            case SETUP -> room.capabilities().editSetup();
            case SHARING -> room.capabilities().manageSharing();
        };
    }
    public static Screen route(Screen requested) {
        requested = net.methanium.veiled.client.voice.SvcClientUiAdapter.returning(Minecraft.getInstance().gui.screen(), requested);
        if (!required()) return requested;
        if (requested instanceof net.minecraft.client.gui.screens.DisconnectedScreen
                || requested instanceof net.minecraft.client.gui.screens.ErrorScreen
                || requested instanceof net.minecraft.client.gui.screens.ConnectScreen) return requested;
        if (requested instanceof RecapOwnedSurface recap && recap.allowedInCurrentRoom()) return requested;
        var current = Minecraft.getInstance().gui.screen();
        if (current instanceof RecapOwnedSurface recap && recap.allowedInCurrentRoom() && isSetupScreen(requested)) return current;
        if (ClientRoomState.view() == null) return joining;
        if (isSetupScreen(requested)
                && !ClientRoomState.view().capabilities().editSetup()) return root();
        if ((permitted(current) || current==root || current instanceof RecapOwnedSurface) && requested!=null && !children.containsKey(requested)
                && (requested instanceof net.minecraft.client.gui.screens.options.controls.KeyBindsScreen
                    || requested instanceof net.minecraft.client.gui.screens.options.MouseSettingsScreen
                    || net.methanium.veiled.client.voice.SvcClientUiAdapter.permitted(requested))) child(requested);
        if (requested != null && (requested == root || permitted(requested))) return requested;
        return root();
    }
    public static void surfaceChanged() {
        reconcile(NavigationReason.SERVER_SURFACE);
    }
    public static void reconcile(NavigationReason why) {
        var client = Minecraft.getInstance();
        boolean next = required();
        if (next) {
            var requested = route(client.gui.screen());
            if (requested != client.gui.screen()) {
                reason = why;
                if (why == NavigationReason.RECONCILE) net.methanium.veiled.client.diagnostics.ClientDiagnostics.signal(DiagnosticSignal.UNEXPECTED_SCREEN_REPAIR);
                client.gui.setScreen(requested);
            }
        } else if (ClientRoomSession.phase()==ClientRoomSession.Phase.ACTIVE_MATCH
                && (locked || isSetupScreen(client.gui.screen())) && ClientRoomState.view()!=null
                && (ClientRoomState.view().surface()==PlayerSurface.ACTIVE_PARTICIPANT
                    || ClientRoomState.view().surface()==PlayerSurface.ACTIVE_OBSERVER)) {
            releaseTransientScreens();client.gui.setScreen(null);
        }
        locked = next;
    }
    public static void screenChanged(Screen selected) {
        if (selected == previousScreen) return;
        var from = net.methanium.veiled.client.diagnostics.RoomDiagnosticScene.classify(previousScreen);
        var to = net.methanium.veiled.client.diagnostics.RoomDiagnosticScene.classify(selected);
        net.methanium.veiled.client.diagnostics.RoomDiagnosticScene.changed();
        if (required() || locked) net.methanium.veiled.client.diagnostics.ClientDiagnostics.navigation(new UiMark(
            System.nanoTime(), reason, from, to, required(), permitted(selected),
            ClientRoomState.view() != null && ClientRoomState.view().capabilities().editSetup()));
        previousScreen = selected;
        var retained=Collections.newSetFromMap(new IdentityHashMap<Screen,Boolean>());
        Screen ancestor=selected;
        while(ancestor!=null && retained.add(ancestor)) {
            var entry=children.get(ancestor);ancestor=entry==null?null:entry.parent();
        }
        children.keySet().retainAll(retained);
        reason = NavigationReason.USER_OPEN;
    }
    public static void openRoot() { if (required()) Minecraft.getInstance().gui.setScreen(root()); }
    public static void back(Screen parent) {reason=NavigationReason.USER_BACK;Minecraft.getInstance().gui.setScreen(parent);}
    public static boolean isSetupScreen(Screen screen) {
        return screen instanceof SetupDashboardScreen || screen instanceof SetupScreen
            || screen instanceof net.methanium.veiled.client.hosting.HostCatalogueScreen catalogue && catalogue.roomSelection()
            || screen instanceof VeiledSubScreen child && isSetupScreen(child.backScreen());
    }
    public static boolean shortcut(KeyEvent event) {
        return shortcut(mapping -> mapping.matches(event));
    }
    public static boolean shortcut(net.minecraft.client.input.MouseButtonEvent event) {
        return shortcut(mapping -> mapping.matchesMouse(event));
    }
    private static boolean shortcut(java.util.function.Predicate<net.minecraft.client.KeyMapping> matches) {
        if (!required() || ClientRoomState.view() == null) return false;
        var client = Minecraft.getInstance();
        if (client.gui.screen() != null && (client.gui.screen().isInputCaptured() || editingText(client.gui.screen()))) return false;
        if (matches.test(VeiledKeyMappings.OPEN_MAP)) { reason=NavigationReason.SHORTCUT;root().showMaps(); openRoot(); return true; }
        if (matches.test(VeiledKeyMappings.OPEN_BOOK_AND_LETTER) || matches.test(client.options.keyInventory)) {
            reason=NavigationReason.SHORTCUT;root().showBook(); openRoot(); return true;
        }
        return false;
    }
    public static void openResult() { net.methanium.veiled.client.recap.ClientMatchRecapStore.openLast(); }
    public static boolean belongsToRecap(Screen screen, net.methanium.veiled.recap.model.RecapKey key) {
        var visited = Collections.newSetFromMap(new IdentityHashMap<Screen, Boolean>());
        while (screen != null && visited.add(screen)) {
            if (screen instanceof RecapOwnedSurface recap) return recap.recapKey().equals(key) && recap.allowedInCurrentRoom();
            var entry = children.get(screen);
            if (entry == null || !permitted(screen)) return false;
            screen = entry.parent();
        }
        return false;
    }
    static boolean editingText(net.minecraft.client.gui.components.events.ContainerEventHandler container) {
        var focused = container.getFocused();
        return focused instanceof net.minecraft.client.gui.components.EditBox
            || focused instanceof net.minecraft.client.gui.components.events.ContainerEventHandler child && editingText(child);
    }
    public static void openTerm(String id) { root().openTerm(id); openRoot(); }
    public static void beginDisconnect() {
        var listener=Minecraft.getInstance().getConnection();
        if(listener==null)return;
        var owner=ClientRoomSession.token(listener.getConnection());
        if(owner!=null){reason=NavigationReason.DISCONNECT;ClientRoomSession.beginClosing(owner);}
    }
    public static void releaseTransientScreens() { children.clear(); RoomInputRouter.reset(); net.methanium.veiled.client.voice.SvcClientUiAdapter.clear(); }
    public static void clear() { locked = false; root = null; epoch = null; releaseTransientScreens(); }
}
