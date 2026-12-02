package net.methanium.veiled.client.screen.setup.room;
import net.methanium.veiled.client.screen.cartography.viewer.MapViewerScreen;
import net.methanium.veiled.client.screen.cartography.viewer.MapLoadingScreen;
import net.methanium.veiled.client.screen.cartography.viewer.PublishedCartographyScreen;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.screen.book.workspace.LocalBookAndLetterScreen;
import net.methanium.veiled.client.screen.book.workspace.BookAndLetterScreen;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.recap.RecapOwnedSurface;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.HashSet;
import java.util.Set;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.*;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;

public final class RoomInputRouter {
    private static final Set<InputConstants.Key> held = new HashSet<>();
    private static final Set<InputConstants.Key> recapHeld = new HashSet<>();
    private static final Set<InputConstants.Key> recapNavigationHeld = new HashSet<>();
    private static final Set<Integer> heldMouse=new HashSet<>();
    private static final Set<Integer> recapMouseHeld = new HashSet<>();
    private RoomInputRouter() {}
    public static void register() {
        ScreenEvents.BEFORE_INIT.register((client, screen, width, height) -> {
            ScreenKeyboardEvents.allowKeyPress(screen).register((current, event) -> !consume(current, event));
            ScreenKeyboardEvents.beforeKeyRelease(screen).register((current, event) -> {
                held.remove(InputConstants.getKey(event)); recapHeld.remove(InputConstants.getKey(event)); recapNavigationHeld.remove(InputConstants.getKey(event));
            });
            ScreenMouseEvents.allowMouseClick(screen).register((current,event) -> !consume(current,event));
            ScreenMouseEvents.beforeMouseRelease(screen).register((current,event) -> { heldMouse.remove(event.button()); recapMouseHeld.remove(event.button()); });
        });
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            if (!client.getWindow().isFocused()) reset();
            else {
                recapHeld.removeIf(key -> !InputConstants.isKeyDown(key.getValue()));
                recapNavigationHeld.removeIf(key -> !InputConstants.isKeyDown(key.getValue()));
                int mouseButtons = org.lwjgl.sdl.SDLMouse.nSDL_GetMouseState(0, 0);
                recapMouseHeld.removeIf(button -> (mouseButtons & (1 << (button - 1))) == 0);
                heldMouse.removeIf(button -> (mouseButtons & (1 << (button - 1))) == 0);
                if (!recapHeld.isEmpty() || !recapMouseHeld.isEmpty()) drainRecapBindings(client);
                if (!RoomNavigation.required()) { held.clear(); heldMouse.clear(); }
                else held.removeIf(key -> !InputConstants.isKeyDown(key.getValue()));
            }
        });
    }
    public static boolean consume(Screen screen, KeyEvent event) {
        var client = Minecraft.getInstance();
        if (recapHeld.contains(InputConstants.getKey(event))) { drainRecapBindings(client); return true; }
        if (screen instanceof RecapOwnedSurface && isRecapClose(event, client)) {
            if (recapHeld.add(InputConstants.getKey(event))) screen.onClose();
            drainRecapBindings(client);
            return true;
        }
        if (screen instanceof RecapOwnedSurface && (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_SPACE)
                && !recapNavigationHeld.add(InputConstants.getKey(event))) return true;
        if (screen instanceof RecapOwnedSurface && net.methanium.veiled.client.voice.SvcClientUiAdapter.matches(event, screen)) {
            if (recapNavigationHeld.add(InputConstants.getKey(event))) net.methanium.veiled.client.voice.SvcClientUiAdapter.shortcut(event, screen);
            return true;
        }
        if (RoomNavigation.required() && event.key() == InputConstants.KEY_ESCAPE
                && client.getConnection() != null
                && ClientRoomSession.currentConnection(client.getConnection().getConnection())) {
            return !held.add(InputConstants.getKey(event));
        }
        if (net.methanium.veiled.client.BookGameplayInput.reserves(screen, event)) return false;
        if (!RoomNavigation.required() && !net.methanium.veiled.client.MenuInputCapture.captured(screen)
                && closeShortcut(screen, mapping -> mapping.matches(event))) return true;
        if (!allowed(screen)) return false;
        var key = InputConstants.getKey(event);
        if (screen instanceof RecapOwnedSurface) return net.methanium.veiled.client.voice.SvcClientUiAdapter.shortcut(event, screen);
        if (!held.add(key)) return net.methanium.veiled.client.VeiledKeyMappings.OPEN_MAP.matches(event)
            || net.methanium.veiled.client.VeiledKeyMappings.matchesBookAndLetter(event)
            || client.options.keyInventory.matches(event) || net.methanium.veiled.client.voice.SvcClientUiAdapter.matches(event,screen);
        return net.methanium.veiled.client.voice.SvcClientUiAdapter.shortcut(event,screen) || RoomNavigation.shortcut(event);
    }
    private static boolean isRecapClose(KeyEvent event, Minecraft client) {
        return event.key() == InputConstants.KEY_ESCAPE || client.options.keyInventory.matches(event)
            || net.methanium.veiled.client.VeiledKeyMappings.matchesBookAndLetter(event);
    }
    private static void drainRecapBindings(Minecraft client) {
        while (client.options.keyInventory.consumeClick()) {}
        while (net.methanium.veiled.client.VeiledKeyMappings.OPEN_BOOK_AND_LETTER.consumeClick()) {}
    }
    public static boolean consume(Screen screen,net.minecraft.client.input.MouseButtonEvent event){
        var client = Minecraft.getInstance();
        if (recapMouseHeld.contains(event.button())) { drainRecapBindings(client); return true; }
        if (screen instanceof RecapOwnedSurface && (client.options.keyInventory.matchesMouse(event)
                || net.methanium.veiled.client.VeiledKeyMappings.OPEN_BOOK_AND_LETTER.matchesMouse(event))) {
            recapMouseHeld.add(event.button()); screen.onClose(); drainRecapBindings(client); return true;
        }
        if (screen instanceof RecapOwnedSurface && net.methanium.veiled.client.voice.SvcClientUiAdapter.matches(event, screen)) {
            if (heldMouse.add(event.button())) net.methanium.veiled.client.voice.SvcClientUiAdapter.shortcut(event, screen);
            return true;
        }
        if (net.methanium.veiled.client.BookGameplayInput.reserves(screen, event)) return false;
        if (!RoomNavigation.required() && !net.methanium.veiled.client.MenuInputCapture.captured(screen)
                && closeShortcut(screen, mapping -> mapping.matchesMouse(event))) return true;
        if (!allowed(screen)) return false;
        boolean voice = net.methanium.veiled.client.voice.SvcClientUiAdapter.matches(event, screen);
        boolean navigation = net.methanium.veiled.client.VeiledKeyMappings.OPEN_MAP.matchesMouse(event)
            || net.methanium.veiled.client.VeiledKeyMappings.OPEN_BOOK_AND_LETTER.matchesMouse(event)
            || client.options.keyInventory.matchesMouse(event);
        if (!voice && !navigation) return false;
        if (heldMouse.add(event.button())) {
            if (voice) net.methanium.veiled.client.voice.SvcClientUiAdapter.shortcut(event, screen);
            else RoomNavigation.shortcut(event);
        }
        return true;
    }
    private static boolean closeShortcut(Screen screen, java.util.function.Predicate<net.minecraft.client.KeyMapping> matches) {
        var client = Minecraft.getInstance();
        boolean book = (screen instanceof BookAndLetterScreen<?> || screen instanceof LocalBookAndLetterScreen)
            && (matches.test(net.methanium.veiled.client.VeiledKeyMappings.OPEN_BOOK_AND_LETTER) || matches.test(client.options.keyInventory));
        boolean map = (screen instanceof MapViewerScreen || screen instanceof MapLoadingScreen || screen instanceof PublishedCartographyScreen)
            && matches.test(net.methanium.veiled.client.VeiledKeyMappings.OPEN_MAP);
        if (!book && !map) return false;
        screen.onClose();
        return true;
    }
    private static boolean allowed(Screen screen){
        var client=Minecraft.getInstance();
        return RoomNavigation.required() && client.getConnection()!=null
            && ClientRoomSession.currentConnection(client.getConnection().getConnection())
            && !screen.isInputCaptured() && !RoomNavigation.editingText(screen);
    }
    public static void reset() {
        held.clear(); heldMouse.clear(); recapHeld.clear(); recapNavigationHeld.clear(); recapMouseHeld.clear();
    }
}
