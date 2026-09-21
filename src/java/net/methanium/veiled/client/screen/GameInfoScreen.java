package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.components.Button;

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
            addInfo("Phase: " + view.phase() + "  Round: " + view.round(), y);
            y += 23;
            addInfo("Countdown: " + view.ticksRemaining(), y);
            y += 23;
            long alive = view.players().stream().filter(value -> value.alive()).count();
            addInfo("Alive: " + alive + "  Dead: " + (view.players().size() - alive), y);
            y += 23;
            addInfo("Archetypes: " + view.publicPreset().villagers() + " villagers, "
                + view.publicPreset().burdeners() + " burdeners, "
                + view.publicPreset().accomplices() + " accomplices, "
                + view.publicPreset().instigators() + " instigators", y);
            y += 23;
            addInfo("Meeting: " + view.meeting().state(), y);
            y += 23;
            addInfo("Nominee: " + name(view, view.meeting().currentNominee()), y);
            y += 23;
            addInfo("Current voter: " + name(view, view.meeting().currentVoter()), y);
            y += 23;
            addInfo("Execution board: " + view.meeting().boardOccupants().size(), y);
            y += 23;
            for (var action : view.publicActions()) {
                addInfo("Public: " + name(view, action.actorId()) + " used " + action.abilityId(), y);
                y += 23;
            }
        }
        addRenderableWidget(Button.builder(Component.literal("Back"), button -> minecraft.gui.setScreen(back))
            .bounds(width / 2 - 100, y, 200, 20).build());
    }

    private void addInfo(String text, int y) {
        Button info = Button.builder(Component.literal(text), button -> {})
            .bounds(width / 2 - 180, y, 360, 20).build();
        info.active = false;
        addRenderableWidget(info);
    }

    private String name(net.methanium.veiled.network.view.PlayerGameView view, java.util.UUID id) {
        if (id == null) return "-";
        return view.players().stream().filter(player -> player.id().equals(id))
            .map(player -> player.name()).findFirst().orElse(id.toString());
    }

    @Override
    public void refreshFromView() {
        clearWidgets();
        init();
    }
}
