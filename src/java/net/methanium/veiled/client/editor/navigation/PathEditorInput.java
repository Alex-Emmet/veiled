package net.methanium.veiled.client.editor.navigation;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.sdl.SDLMouse;

public final class PathEditorInput {
    private static final OwnedPress ATTACK = new OwnedPress();
    private static final OwnedPress USE = new OwnedPress();
    private static boolean wasActive;
    private static boolean wasFocused;

    private PathEditorInput() {}

    public static void reconcile(Minecraft client) {
        boolean focused = client.isWindowActive();
        boolean active = PathEditorTool.active(client);
        if (active && !wasActive || focused && !wasFocused) {
            if (active || ATTACK.suppress(false)) ATTACK.adopt(physicalDown(client.options.keyAttack));
            if (active || USE.suppress(false)) USE.adopt(physicalDown(client.options.keyUse));
        }
        if (wasFocused && !focused && PathEditorTool.enabled()) PathEditorTool.screenOpened();
        wasActive = active;
        wasFocused = focused;
    }

    public static void transition(Minecraft client, InputConstants.Key key, int action) {
        if (action != 0 && action != 1) return;
        boolean active = PathEditorTool.active(client);
        boolean attack = transition(client.options.keyAttack, key, ATTACK, action, active);
        boolean use = transition(client.options.keyUse, key, USE, action, active);
        if (attack || use) PathEditorTool.click(client, attack);
    }

    private static boolean transition(KeyMapping mapping, InputConstants.Key key, OwnedPress press, int action, boolean active) {
        if (!mapping.matches(key)) return false;
        if (action == 1) return press.press(active);
        if (press.suppress(active)) {
            drain(mapping);
            mapping.setDown(false);
        }
        press.release();
        return false;
    }

    public static void drain(Minecraft client) {
        reconcile(client);
        if (suppressesAttack(client)) drain(client.options.keyAttack);
        if (suppressesUse(client)) {
            drain(client.options.keyUse);
            client.options.keyUse.setDown(false);
        }
    }

    public static boolean suppressesAttack(Minecraft client) {
        return ATTACK.suppress(PathEditorTool.active(client));
    }

    public static boolean suppressesUse(Minecraft client) {
        return USE.suppress(PathEditorTool.active(client));
    }

    private static void drain(KeyMapping key) {
        while (key.consumeClick()) { }
    }

    private static boolean physicalDown(KeyMapping mapping) {
        if (mapping.isUnbound()) return false;
        var key = KeyMappingHelper.getBoundKeyOf(mapping);
        return switch (key.getType()) {
            case KEYBOARD -> InputConstants.isKeyDown(key.getValue());
            case MOUSE -> (SDLMouse.nSDL_GetMouseState(0, 0) & 1 << (key.getValue() - 1)) != 0;
        };
    }
}
