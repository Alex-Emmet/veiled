package net.methanium.veiled.client.screen;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

public abstract class VeiledSubScreen extends Screen implements LiveVeiledScreen, net.methanium.veiled.client.VeiledScreenInputPolicy {
    private final Screen back;

    protected VeiledSubScreen(Screen back, Component title) {
        super(title);
        this.back = back;
        net.methanium.veiled.client.observer.ObserverReferenceNavigation.child(back, this);
    }

    @Override public void tick() {
        if (!net.methanium.veiled.client.observer.ObserverReferenceNavigation.authorized(this))
            minecraft.gui.setScreen(null);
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
        if (minecraft != null) RoomNavigation.back(back);
    }

    public final Screen backScreen() {
        return back;
    }

    @Override
    public void onClose() { goBack(); }
    @Override public boolean allowGameplayHotkeys() { return net.methanium.veiled.client.BookGameplayInput.eligible(this); }
    @Override public boolean isPauseScreen() { return !RoomNavigation.required() && super.isPauseScreen(); }

    @Override
    public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics,
            int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        VeiledScreenText.title(graphics, font, title, width);
    }
}
