package net.methanium.veiled.client;

import net.methanium.veiled.client.session.*;

import java.util.HashSet;
import java.util.Set;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.methanium.veiled.client.screen.book.screen.BookSurface;
import net.methanium.veiled.client.screen.inventory.VeiledScreen;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.client.input.KeyEvent;

public final class VeiledMenuInput {
    private static final Set<InputConstants.Key> HELD_KEYS = new HashSet<>();

    private VeiledMenuInput() {}

    public static void register() {
        ScreenEvents.BEFORE_INIT.register((client, screen, width, height) -> {
            var guard = net.methanium.veiled.Veiled.id("onboarding_input_guard");
            var dispatch = net.methanium.veiled.Veiled.id("menu_gameplay_input");
            var keys = ScreenKeyboardEvents.allowKeyPress(screen);
            keys.addPhaseOrdering(guard, dispatch);
            keys.addPhaseOrdering(dispatch, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
            keys.register(dispatch, (current, event) -> {
                if (BookGameplayInput.reserves(current, event)
                        && net.methanium.veiled.client.voice.SvcClientUiAdapter.matches(event, current)) {
                    if (HELD_KEYS.add(InputConstants.getKey(event))) net.methanium.veiled.client.voice.SvcClientUiAdapter.shortcut(event, current);
                    return false;
                }
                if (allowHandGestures(client, current) && VeiledKeyMappings.isGameplayShortcut(event)
                        && !net.methanium.veiled.client.onboarding.ClientOnboarding.suppressGameplayShortcut(current, event)) {
                    if (HELD_KEYS.add(InputConstants.getKey(event))) {
                        if (allowMovement(client, current)) setMovementKeyState(client, event, true);
                        VeiledKeyMappings.onScreenKeyPressed(client, event);
                    }
                    return false;
                }
                return !(allowGameplayHotkeys(client, current)
                    && current instanceof VeiledScreen inventory
                    && VeiledKeyMappings.matchesBookAndLetter(event) && inventory.openBookAndLetters());
            });
            ScreenKeyboardEvents.beforeKeyPress(screen).register((ignored, event) -> {
                if (!HELD_KEYS.add(InputConstants.getKey(event))) return;
                if (allowMovement(client, screen)) setMovementKeyState(client, event, true);
                else releaseMovement(client);
            });
            var clicks = ScreenMouseEvents.allowMouseClick(screen);
            clicks.addPhaseOrdering(guard, dispatch);
            clicks.addPhaseOrdering(dispatch, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
            clicks.register(dispatch, (current, event) -> {
                if (BookGameplayInput.reserves(current, event)
                        && net.methanium.veiled.client.voice.SvcClientUiAdapter.matches(event, current)) {
                    net.methanium.veiled.client.voice.SvcClientUiAdapter.shortcut(event, current);
                    return false;
                }
                if (net.methanium.veiled.client.onboarding.ClientOnboarding.suppressGameplayShortcut(current, event)) return true;
                if (allowHandGestures(client, current) && VeiledKeyMappings.onScreenMousePressed(client, event)) return false;
                return !(allowGameplayHotkeys(client, current)
                    && current instanceof VeiledScreen inventory
                    && VeiledKeyMappings.OPEN_BOOK_AND_LETTER.matchesMouse(event) && inventory.openBookAndLetters());
            });
            ScreenKeyboardEvents.beforeKeyRelease(screen).register((ignored, event) -> {
                HELD_KEYS.remove(InputConstants.getKey(event));
                // Releases must still work after focusing a text field or changing screens.
                if (client.player != null) {
                    setMovementKeyState(client, event, false);
                }
            });
        });
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (allowMovement(client, screen)) {
                restoreHeld(client.options.keyUp);
                restoreHeld(client.options.keyDown);
                restoreHeld(client.options.keyLeft);
                restoreHeld(client.options.keyRight);
                restoreHeld(client.options.keyJump);
            }
        });
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            if (client.gui.screen() != null && !allowMovement(client, client.gui.screen())) releaseMovement(client);
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            // A key may be released in gameplay after its menu has closed.
            HELD_KEYS.removeIf(key -> !InputConstants.isKeyDown(key.getValue()));
            if (client.player == null) {
                HELD_KEYS.clear();
            }
        });
    }

    static boolean allowMovement(Minecraft client, Screen screen) {
        return client.player != null
            && screen instanceof VeiledScreenInputPolicy policy && policy.allowMovement()
            && !MenuInputCapture.captured(screen);
    }

    static boolean allowGameplayHotkeys(Minecraft client, Screen screen) {
        return client.player != null && ClientGameState.inGame()
            && screen instanceof VeiledScreenInputPolicy policy && policy.allowGameplayHotkeys()
            && !MenuInputCapture.captured(screen);
    }

    private static boolean allowHandGestures(Minecraft client, Screen screen) {
        var room = ClientRoomState.view();
        boolean lobbyBookOrInventory = room != null && room.matchId() == null && room.surface() == PlayerSurface.PUBLIC_LOBBY
            && (screen instanceof BookSurface || screen instanceof VeiledScreen
                || screen instanceof InventoryScreen || screen instanceof CreativeModeInventoryScreen);
        return client.player != null && (ClientGameState.inGame() || lobbyBookOrInventory) && !ClientAudienceState.observing()
            && !net.methanium.veiled.client.screen.setup.room.RoomNavigation.required()
            && !(screen instanceof KeyBindsScreen bindings && bindings.selectedKey != null)
            && !MenuInputCapture.captured(screen);
    }

    private static void releaseMovement(Minecraft client) {
        for (var key : new KeyMapping[] { client.options.keyUp, client.options.keyDown,
                client.options.keyLeft, client.options.keyRight, client.options.keyJump,
                client.options.keyShift, client.options.keySprint }) key.setDown(false);
    }

    private static void setMovementKeyState(Minecraft client, KeyEvent event, boolean down) {
        for (var mapping : new KeyMapping[] {
            client.options.keyUp,
            client.options.keyDown,
            client.options.keyLeft,
            client.options.keyRight,
            client.options.keyJump,
            client.options.keyShift,
            client.options.keySprint
        }) {
            if (mapping.matches(event)) {
                mapping.setDown(down);
            }
        }
    }

    private static void restoreHeld(KeyMapping mapping) {
        var key = KeyMappingHelper.getBoundKeyOf(mapping);
        // Sneak and sprint are excluded because toggle mappings have different semantics.
        if (key.getType() == InputConstants.Type.KEYBOARD) {
            mapping.setDown(InputConstants.isKeyDown(key.getValue()));
        }
    }
}
