package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

public abstract class VeiledSubScreen extends Screen implements LiveVeiledScreen {
    private final Screen back;

    protected VeiledSubScreen(Screen back, Component title) {
        super(title);
        this.back = back;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (minecraft != null && minecraft.options.keyInventory.matches(event)) {
            goBack();
            return true;
        }
        return super.keyPressed(event);
    }

    protected final void goBack() {
        if (minecraft != null) minecraft.gui.setScreen(back);
    }

    protected final Screen backScreen() {
        return back;
    }
}
