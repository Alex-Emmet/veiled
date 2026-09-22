package net.methanium.veiled.client.screen;

import net.methanium.veiled.network.view.RolePublicView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class PossibleRoleDetailScreen extends Screen implements LiveVeiledScreen {
    private final Screen back;
    private final RolePublicView role;

    public PossibleRoleDetailScreen(Screen back, RolePublicView role) {
        super(Component.translatable(role.name()));
        this.back = back;
        this.role = role;
    }

    @Override protected void init() {
        int y = 40;
        addInfo(Component.translatable(role.description()), y);
        y += 30;
        addInfo(Component.translatable("screen.veiled.role.team", Component.translatable(
            "team.veiled." + role.team().toLowerCase(java.util.Locale.ROOT))), y);
        y += 23;
        addInfo(Component.translatable("screen.veiled.role.archetype", Component.translatable(
            "archetype.veiled." + role.archetype().toLowerCase(java.util.Locale.ROOT))), y);
        y += 23;
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), button -> minecraft.gui.setScreen(back))
            .bounds(width / 2 - 100, y + 20, 200, 20).build());
    }

    private void addInfo(Component text, int y) {
        Button button = Button.builder(text, ignored -> {}).bounds(width / 2 - 180, y, 360, 20).build();
        button.active = false;
        addRenderableWidget(button);
    }

    @Override public void refreshFromView() {}
}
