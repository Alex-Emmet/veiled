package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.VeiledClientActions;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.network.view.AbilityView;

public final class ActionScreen
        extends Screen implements LiveVeiledScreen {

    private final Screen back;

    public ActionScreen(
        Screen back
    ) {
        super(
            Component.translatable(
                "screen.veiled.actions"
            )
        );

        this.back = back;
    }

    @Override
    protected void init() {
        int y = 35;
        var view = ClientGameState.view();
        if (view != null) {
            for (var ability : view.abilities()) {
                if (!ability.manual()) continue;
                String status = ability.selectionLocked() ? "Locked"
                    : ability.availableNow() ? "Available"
                    : ability.usesRemaining() == 0 ? "Used" : "Unavailable";
                Button button = Button.builder(Component.translatable(ability.name()), ignored ->
                    activate(ability)
                ).bounds(width / 2 - 100, y, 200, 20).build();
                button.active = ability.availableNow();
                addRenderableWidget(button);
                y += 25;
            }
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), button -> minecraft.gui.setScreen(back))
            .bounds(width / 2 - 100, y, 200, 20).build());
    }

    private void activate(AbilityView ability) {
        switch (ability.targetSpec().kind()) {
            case NONE -> {
                VeiledClientActions.selectAbility(ability.instanceId(), new AbilityTarget.NoTarget());
                minecraft.gui.setScreen(back);
            }
            case PLAYER -> minecraft.gui.setScreen(new PlayerSelectScreen(this, ability.instanceId(), false));
            case PLAYER_LIST -> minecraft.gui.setScreen(new MultiPlayerSelectScreen(this, ability));
            case PLAYER_ROLE_GUESS -> minecraft.gui.setScreen(new RoleGuessScreen(this, ability));
            case GUESS_LIST -> minecraft.gui.setScreen(new GuessListScreen(this, ability));
            case TEXT -> {}
        }
    }

    @Override
    public void refreshFromView() {
        clearWidgets();
        init();
    }
}
