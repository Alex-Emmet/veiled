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
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;

public final class VeiledMenuInput {
    private static final Set<InputConstants.Key> HELD_KEYS = new HashSet<>();

    private VeiledMenuInput() {}

    public static void register() {
        ScreenEvents.BEFORE_INIT.register((client, screen, width, height) -> {
            ScreenKeyboardEvents.allowKeyPress(screen).register((ignored, event) ->
                !(allowGameplayHotkeys(client, screen)
                    && screen instanceof net.methanium.veiled.client.screen.inventory.VeiledScreen inventory
                    && VeiledKeyMappings.matchesBookAndLetter(event) && inventory.openBookAndLetters()));
            ScreenKeyboardEvents.beforeKeyPress(screen).register((ignored, event) -> {
                if (!HELD_KEYS.add(InputConstants.getKey(event))) {
                    return;
                }

                if (allowMovement(client, screen)) setMovementKeyState(client, event, true);
                else releaseMovement(client);
                if (allowGameplayHotkeys(client, screen)
                        && !net.methanium.veiled.client.onboarding.ClientOnboarding.suppressGameplayShortcut(screen))
                    VeiledKeyMappings.onScreenKeyPressed(client, event);
            });
            ScreenMouseEvents.allowMouseClick(screen).register((ignored, event) -> {
                if (!allowGameplayHotkeys(client, screen)) return true;
                if (net.methanium.veiled.client.onboarding.ClientOnboarding.suppressGameplayShortcut(screen)) return true;
                if (screen instanceof net.methanium.veiled.client.screen.inventory.VeiledScreen inventory
                        && VeiledKeyMappings.OPEN_BOOK_AND_LETTER.matchesMouse(event) && inventory.openBookAndLetters()) return false;
                return !VeiledKeyMappings.onScreenMousePressed(client, event);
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
            && !screen.isInputCaptured() && !textInputFocused(screen);
    }

    static boolean allowGameplayHotkeys(Minecraft client, Screen screen) {
        return client.player != null && ClientGameState.inGame()
            && screen instanceof VeiledScreenInputPolicy policy && policy.allowGameplayHotkeys()
            && !screen.isInputCaptured() && !textInputFocused(screen);
    }

    private static boolean textInputFocused(Screen screen) {
        net.minecraft.client.gui.components.events.GuiEventListener focused = screen.getFocused();
        while (focused instanceof net.minecraft.client.gui.components.events.ContainerEventHandler container) {
            focused = container.getFocused();
        }
        return focused instanceof EditBox;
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
