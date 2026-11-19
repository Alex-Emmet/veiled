package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.screen.*;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class RoomJoiningScreen extends Screen {
    RoomJoiningScreen() { super(Component.translatable("connect.joining")); }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int x, int y, float delta) {
        graphics.centeredText(font, getTitle(), width / 2, height / 2, 0xFFFFFFFF);
        super.extractRenderState(graphics, x, y, delta);
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean shouldCloseOnEsc() { return false; }
}
