package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public interface RoomPage {
    void mount(RoomPageHost host);
    void extractContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY);
    boolean scroll(double amount);
    void refresh();
    void tick();
    default void unmount() {}
    default void close() {}
}
