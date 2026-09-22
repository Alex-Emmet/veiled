package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.ClientText;
import net.methanium.veiled.client.VeiledClientActions;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.network.view.PendingPromptView;

public final class PromptSelectScreen extends Screen implements LiveVeiledScreen {
    private final Screen back;
    private final PendingPromptView prompt;

    public PromptSelectScreen(Screen back, PendingPromptView prompt) {
        super(ClientText.ability(prompt.abilityId()));
        this.back = back;
        this.prompt = prompt;
    }

    @Override
    protected void init() {
        int y = 35;
        var view = ClientGameState.view();
        if (prompt.canAnswer() && view != null && prompt.targetSpec().kind()
                == net.methanium.veiled.game.ability.TargetInputKind.PLAYER) {
            for (var player : view.players()) {
                if (prompt.targetSpec().livingOnly() && !player.alive()) continue;
                if (!prompt.targetSpec().allowSelf() && player.id().equals(view.selfId())) continue;
                addRenderableWidget(Button.builder(Component.literal(player.name()), ignored -> {
                    VeiledClientActions.answerPrompt(prompt.promptId(),
                        new AbilityTarget.PlayerTarget(player.id()));
                    minecraft.gui.setScreen(back);
                }).bounds(width / 2 - 100, y, 200, 20).build());
                y += 24;
            }
        }
        if (prompt.canAnswer() && prompt.choiceRequirement() == ChoiceRequirement.OPTIONAL) {
            addRenderableWidget(Button.builder(Component.translatable("gui.veiled.skip"), ignored -> {
                VeiledClientActions.skipPrompt(prompt.promptId());
                minecraft.gui.setScreen(back);
            }).bounds(width / 2 - 100, y, 200, 20).build());
            y += 24;
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"),
            ignored -> minecraft.gui.setScreen(back))
            .bounds(width / 2 - 100, y, 200, 20).build());
    }

    @Override
    public void refreshFromView() {
        var view = ClientGameState.view();
        boolean pending = view != null && view.prompts().stream()
            .anyMatch(value -> value.promptId().equals(prompt.promptId()) && value.canAnswer());
        if (!pending) {
            minecraft.gui.setScreen(back);
            return;
        }
        clearWidgets();
        init();
    }
}
