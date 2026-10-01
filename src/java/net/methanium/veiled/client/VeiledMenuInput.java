package net.methanium.veiled.client;

import java.util.HashSet;
import java.util.Set;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.client.input.KeyEvent;

public final class VeiledMenuInput {
    private static final Set<InputConstants.Key> HELD_KEYS = new HashSet<>();

    private VeiledMenuInput() {}

    public static void register() {
        ScreenEvents.BEFORE_INIT.register((client, screen, width, height) -> {
            ScreenKeyboardEvents.beforeKeyPress(screen).register((ignored, event) -> {
                if (!shouldPassThrough(client, screen)
                        || !HELD_KEYS.add(InputConstants.getKey(event))) {
                    return;
                }

                setMovementKeyState(client, event, true);
                VeiledKeyMappings.onScreenKeyPressed(client, event);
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
            if (shouldPassThrough(client, screen)) {
                restoreHeld(client.options.keyUp);
                restoreHeld(client.options.keyDown);
                restoreHeld(client.options.keyLeft);
                restoreHeld(client.options.keyRight);
                restoreHeld(client.options.keyJump);
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            // A key may be released in gameplay after its menu has closed.
            HELD_KEYS.removeIf(key -> !InputConstants.isKeyDown(key.getValue()));
            if (client.player == null) {
                HELD_KEYS.clear();
            }
        });
    }

    private static boolean shouldPassThrough(Minecraft client, Screen screen) {
        return client.player != null
            && !(screen instanceof KeyBindsScreen)
            && !screen.isInputCaptured();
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
