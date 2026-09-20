package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.VeiledClientActions;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.network.view.AbilityView;

public final class ActionScreen
        extends Screen {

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
                addRenderableWidget(Button.builder(Component.literal(ability.id()), button ->
                    activate(ability)
                ).bounds(width / 2 - 100, y, 200, 20).build());
                y += 25;
            }
        }
        addRenderableWidget(Button.builder(Component.literal("Back"), button -> minecraft.gui.setScreen(back))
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
            case PLAYER_ROLE_GUESS, GUESS_LIST, TEXT -> {}
        }
    }
}
