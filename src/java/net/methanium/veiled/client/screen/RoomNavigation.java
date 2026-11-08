package net.methanium.veiled.client.screen;

import java.util.*;
import net.methanium.veiled.client.ClientRoomState;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.methanium.veiled.network.view.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;

public final class RoomNavigation {
    private static boolean disconnecting;
    private static boolean locked;
    private static UUID epoch;
    private static PrivateRoomScreen root;
    private static final Set<Screen> children = Collections.newSetFromMap(new WeakHashMap<>());
    private RoomNavigation() {}
    public static boolean required() {
        var room = ClientRoomState.view();
        return !disconnecting && room != null && room.mode() == WaitingMode.PRIVATE_ROOM
            && room.surface() != PlayerSurface.ACTIVE_PARTICIPANT && room.surface() != PlayerSurface.ACTIVE_OBSERVER;
    }
    public static PrivateRoomScreen root() {
        var room = Objects.requireNonNull(ClientRoomState.view());
        if (root == null || !room.roomEpoch().equals(epoch)) {
            epoch = room.roomEpoch(); children.clear(); root = new PrivateRoomScreen();
        }
        return root;
    }
    public static <T extends Screen> T child(T screen) { if (required()) children.add(screen); return screen; }
    public static Screen route(Screen requested) {
        if (!required()) return requested;
        if (isSetupScreen(requested)
                && !ClientRoomState.view().capabilities().editSetup()) return root();
        if (requested != null && (requested == root || children.contains(requested)
                || requested instanceof net.minecraft.client.gui.screens.options.controls.KeyBindsScreen
                || requested instanceof net.minecraft.client.gui.screens.options.MouseSettingsScreen
                || net.methanium.veiled.client.voice.SvcClientUiAdapter.permitted(requested))) return requested;
        return root();
    }
    public static void surfaceChanged() {
        var client = Minecraft.getInstance();
        boolean next = required();
        if (next) {
            var requested = route(client.gui.screen());
            if (requested != client.gui.screen()) client.gui.setScreen(requested);
        } else if (locked || isSetupScreen(client.gui.screen())
                && ClientRoomState.view() != null && (ClientRoomState.view().surface() == PlayerSurface.PREPARING_MATCH
                    || ClientRoomState.view().surface() == PlayerSurface.ACTIVE_PARTICIPANT
                    || ClientRoomState.view().surface() == PlayerSurface.ACTIVE_OBSERVER)) client.gui.setScreen(null);
        locked = next;
    }
    public static void openRoot() { if (required()) Minecraft.getInstance().gui.setScreen(root()); }
    public static boolean isSetupScreen(Screen screen) {
        return screen instanceof SetupDashboardScreen || screen instanceof SetupScreen
            || screen instanceof net.methanium.veiled.client.hosting.HostCatalogueScreen catalogue && catalogue.roomSelection()
            || screen instanceof VeiledSubScreen child && isSetupScreen(child.backScreen());
    }
    public static boolean shortcut(KeyEvent event) {
        if (!required()) return false;
        var client = Minecraft.getInstance();
        if (client.gui.screen() != null && (client.gui.screen().isInputCaptured() || editingText(client.gui.screen()))) return false;
        if (VeiledKeyMappings.OPEN_MAP.matches(event)) { root().showMaps(); openRoot(); return true; }
        if (VeiledKeyMappings.matchesBookAndLetter(event) || client.options.keyInventory.matches(event)) {
            root().showBook(); openRoot(); return true;
        }
        return false;
    }
    public static void openResult() { root().showResult(); openRoot(); }
    private static boolean editingText(net.minecraft.client.gui.components.events.ContainerEventHandler container) {
        var focused = container.getFocused();
        return focused instanceof net.minecraft.client.gui.components.EditBox
            || focused instanceof net.minecraft.client.gui.components.events.ContainerEventHandler child && editingText(child);
    }
    public static void openTerm(String id) { root().openTerm(id); openRoot(); }
    public static void beginDisconnect() { disconnecting = true; }
    public static void clear() { disconnecting = false; locked = false; root = null; epoch = null; children.clear(); }
}
