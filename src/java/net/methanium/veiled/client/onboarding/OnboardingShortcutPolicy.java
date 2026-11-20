package net.methanium.veiled.client.onboarding;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.methanium.veiled.client.MenuInputCapture;
import net.methanium.veiled.client.voice.SvcClientUiAdapter;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;

final class OnboardingShortcutPolicy {
    private OnboardingShortcutPolicy() {}

    static boolean mayHandle(Screen screen, KeyEvent event, KeyMapping shortcut) {
        return shortcut.matches(event) && (screen == null || !MenuInputCapture.captured(screen))
            && !reserved(event) && available(shortcut);
    }

    static boolean available(KeyMapping shortcut) {
        if (shortcut.isUnbound()) return false;
        var key = KeyMappingHelper.getBoundKeyOf(shortcut);
        if (key.getType() == InputConstants.Type.MOUSE) {
            if (SvcClientUiAdapter.reservesTutorialInput(new MouseButtonEvent(0, 0, new MouseButtonInfo(key.getValue(), 0)))) return false;
        } else if (reserved(new KeyEvent(key.getValue(), 0, 0))) return false;
        for (var mapping : Minecraft.getInstance().options.keyMappings) {
            if (mapping != shortcut && mapping.matches(key)) return false;
        }
        return true;
    }

    private static boolean reserved(KeyEvent event) {
        return SvcClientUiAdapter.reservesTutorialInput(event) || event.isCycleFocus() || switch (event.key()) {
            case InputConstants.KEY_ESCAPE, InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER, InputConstants.KEY_SPACE -> true;
            default -> false;
        };
    }
}
