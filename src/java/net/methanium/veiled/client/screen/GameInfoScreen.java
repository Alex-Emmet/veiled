package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.components.Button;
import net.methanium.veiled.client.ClientText;

public final class GameInfoScreen
        extends Screen implements LiveVeiledScreen {

    private final Screen back;

    public GameInfoScreen(
        Screen back
    ) {
        super(
            Component.translatable(
                "screen.veiled.game"
            )
        );

        this.back = back;
    }

    @Override
    protected void init() {
        var view = net.methanium.veiled.client.ClientGameState.view();
        int y = 35;
        if (view != null) {
            addInfo(Component.translatable("screen.veiled.game.phase_round",
                Component.translatable("phase.veiled." + view.phase().name().toLowerCase(java.util.Locale.ROOT)),
                view.round()), y);
            y += 23;
            addInfo(Component.translatable("screen.veiled.game.countdown", view.ticksRemaining()), y);
            y += 23;
            long alive = view.players().stream().filter(value -> value.alive()).count();
            addInfo(Component.translatable("screen.veiled.game.population", alive, view.players().size() - alive), y);
            y += 23;
            addInfo(Component.translatable("screen.veiled.game.archetypes", view.publicPreset().villagers(),
                view.publicPreset().burdeners(), view.publicPreset().accomplices(), view.publicPreset().instigators()), y);
            y += 23;
            addInfo(Component.translatable("screen.veiled.game.meeting_state",
                Component.translatable("meeting.veiled." + view.meeting().state().name().toLowerCase(java.util.Locale.ROOT))), y);
            y += 23;
            addInfo(Component.translatable("screen.veiled.game.nominee",
                ClientText.playerName(view, view.meeting().currentNominee())), y);
            y += 23;
            y += 23;
            addInfo(Component.translatable("screen.veiled.game.execution_board", view.meeting().boardOccupants().size()), y);
            y += 23;
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.possible_roles"), button ->
                minecraft.gui.setScreen(new PossibleRolesScreen(this, 0)))
                .bounds(width / 2 - 100, y, 200, 20).build());
            y += 25;
            for (var action : view.publicActions()) {
                addInfo(Component.translatable("screen.veiled.game.public_action",
                    ClientText.playerName(view, action.actorId()), ClientText.ability(action.abilityId())), y);
                y += 23;
            }
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), button -> minecraft.gui.setScreen(back))
            .bounds(width / 2 - 100, y, 200, 20).build());
    }

    private void addInfo(Component text, int y) {
        Button info = Button.builder(text, button -> {})
            .bounds(width / 2 - 180, y, 360, 20).build();
        info.active = false;
        addRenderableWidget(info);
    }

    @Override
    public void refreshFromView() {
        clearWidgets();
        init();
    }
}
