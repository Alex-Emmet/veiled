package net.methanium.veiled.client.screen;

import net.methanium.veiled.network.view.RolePublicView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class RoleInfoScreen extends VeiledSubScreen {
    private final RolePublicView role;

    public RoleInfoScreen(Screen back, RolePublicView role) {
        super(back, Component.translatable(role.name()));
        this.role = role;
    }

    @Override
    public void refreshFromView() { clearWidgets(); init(); }

    @Override
    protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> goBack())
            .bounds(width / 2 - 100, height - 34, 200, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int left = width / 2 - 150;
        int y = 48;
        for (var line : font.split(Component.translatable(role.description()), 300)) {
            graphics.text(font, line, left, y, 0xFFFFFFFF, true);
            y += font.lineHeight + 2;
        }
        y += 10;
        graphics.text(font, Component.translatable("screen.veiled.role.team", role.team()), left, y, 0xFFFFFFFF, true);
        y += font.lineHeight + 4;
        graphics.text(font, Component.translatable("screen.veiled.role.archetype", role.archetype()), left, y, 0xFFFFFFFF, true);
        y += font.lineHeight + 8;
        graphics.text(font, Component.translatable("screen.veiled.role.scores", role.complexity(), role.stability(),
            role.mimicry()), left, y, 0xFFFFFFFF, true);
    }
}
