package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import java.util.function.IntConsumer;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;

public final class CartographyGridOpacitySlider extends AbstractSliderButton {
    private final IntConsumer onChange;

    public CartographyGridOpacitySlider(int x, int y, int width, int height, int opacity, IntConsumer onChange) {
        super(x, y, width, height, Component.empty(), opacity / 255.0);
        this.onChange = onChange;
        updateMessage();
    }

    @Override protected void updateMessage() {
        setMessage(Component.translatable("screen.veiled.cartography.grid_opacity", Math.round(value * 100)));
    }

    @Override protected void applyValue() { onChange.accept((int) Math.round(value * 255)); }
}
