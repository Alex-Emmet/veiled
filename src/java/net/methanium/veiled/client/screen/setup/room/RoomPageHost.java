package net.methanium.veiled.client.screen.setup.room;

import java.util.function.Consumer;
import java.util.stream.Stream;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;

public record RoomPageHost(Screen screen, Consumer<AbstractWidget> add, Consumer<AbstractWidget> remove, UiRect body) {
    public void clear(Stream<? extends AbstractWidget> widgets) {
        screen.setDragging(false);
        widgets.forEach(remove);
    }

    public void extract(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY,
            java.util.function.Supplier<net.minecraft.network.chat.Component> draw) {
        if (body.width() == 0 || body.height() == 0) return;
        graphics.enableScissor(body.left(), body.top(), body.right(), body.bottom());
        net.minecraft.network.chat.Component tooltip;
        try {
            tooltip = draw.get();
        } finally {
            graphics.disableScissor();
        }
        if (tooltip != null && body.contains(mouseX, mouseY))
            graphics.setTooltipForNextFrame(net.minecraft.client.Minecraft.getInstance().font, tooltip, mouseX, mouseY);
    }

    public void position(AbstractWidget widget, int relativeY) {
        widget.setY(body.top() + relativeY);
        widget.visible = widget.getX() >= body.left() && widget.getRight() <= body.right()
            && widget.getY() >= body.top() && widget.getBottom() <= body.bottom();
        if (!widget.visible && screen.getFocused() == widget) {
            screen.setFocused(null);
            screen.setDragging(false);
        }
    }
}
