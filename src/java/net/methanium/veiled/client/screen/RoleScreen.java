package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.components.Button;

public final class RoleScreen
        extends Screen implements LiveVeiledScreen {

    private final Screen back;

    public RoleScreen(
        Screen back
    ) {
        super(
            Component.translatable(
                "screen.veiled.role"
            )
        );

        this.back = back;
    }

    @Override
    protected void init() {
        var view = net.methanium.veiled.client.ClientGameState.view();
        int y = 35;
        if (view != null) {
            String mimicry = view.ownMimicry() < 0 ? "-" : Integer.toString(view.ownMimicry());
            String[] details = {
                view.ownRoleName(),
                view.ownRoleDescription(),
                "Team: " + view.ownTeam(),
                "Archetype: " + view.ownArchetype(),
                "Complexity: " + view.ownComplexity(),
                "Stability: " + view.ownStability(),
                "Mimicry: " + mimicry
            };
            for (String detail : details) {
                addRenderableWidget(Button.builder(Component.literal(detail), button -> {})
                    .bounds(width / 2 - 140, y, 280, 20).build());
                y += 23;
            }
            for (String condition : view.ownWinConditions()) {
                addRenderableWidget(Button.builder(Component.literal("Win: " + condition), button -> {})
                    .bounds(width / 2 - 140, y, 280, 20).build());
                y += 23;
            }
        }
        addRenderableWidget(Button.builder(Component.literal("Back"), button -> minecraft.gui.setScreen(back))
            .bounds(width / 2 - 100, y, 200, 20).build());
    }

    @Override
    public void refreshFromView() {
        clearWidgets();
        init();
    }
}
