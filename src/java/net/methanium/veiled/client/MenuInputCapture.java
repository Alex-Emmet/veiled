package net.methanium.veiled.client;

import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;

public final class MenuInputCapture {
    private MenuInputCapture() {}

    public static boolean captured(Screen screen) {
        if (screen.isInputCaptured()) return true;
        GuiEventListener focused = screen.getFocused();
        while (focused != null) {
            if (focused instanceof EditBox || focused instanceof MultiLineEditBox) return true;
            if (!(focused instanceof ContainerEventHandler container)) return false;
            focused = container.getFocused();
        }
        return false;
    }
}
