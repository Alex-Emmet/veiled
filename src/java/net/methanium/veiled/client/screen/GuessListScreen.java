package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.ClientText;
import net.methanium.veiled.client.VeiledClientActions;
import net.methanium.veiled.game.ability.PlayerRoleGuess;
import net.methanium.veiled.network.view.AbilityView;

public final class GuessListScreen extends VeiledSubScreen {
    private final AbilityView ability;
    private final List<PlayerRoleGuess> guesses;
    private final UUID selectedPlayer;

    public GuessListScreen(Screen back, AbilityView ability) {
        this(back, ability, List.of(), null);
    }

    private GuessListScreen(Screen back, AbilityView ability, List<PlayerRoleGuess> guesses, UUID selectedPlayer) {
        super(back, ClientText.ability(ability.id()));
        this.ability = ability;
        this.guesses = List.copyOf(guesses);
        this.selectedPlayer = selectedPlayer;
    }

    @Override
    protected void init() {
        int y = 30;
        var view = ClientGameState.view();
        if (selectedPlayer == null && view != null) {
            for (var player : view.players()) {
                if (guesses.size() >= ability.targetSpec().maximumPlayers()) break;
                if (guesses.stream().anyMatch(guess -> guess.player().equals(player.id()))) continue;
                addRenderableWidget(Button.builder(Component.literal(player.name()), ignored ->
                    minecraft.gui.setScreen(new GuessListScreen(backScreen(), ability, guesses, player.id()))
                ).bounds(width / 2 - 100, y, 200, 20).build());
                y += 22;
            }
        } else if (selectedPlayer != null && view != null) {
            addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back_to_players"), ignored ->
                minecraft.gui.setScreen(new GuessListScreen(backScreen(), ability, guesses, null))
            ).bounds(width / 2 - 100, y, 200, 20).build());
            y += 22;
<<<<<<< HEAD
            for (var role : view.roleGuide().stream()
                    .filter(net.methanium.veiled.network.view.RoleGuideEntryView::guessable)
                    .map(net.methanium.veiled.network.view.RoleGuideEntryView::role).toList()) {
=======
            for (var role : view.roleGuide().stream().filter(entry -> entry.category() != net.methanium.veiled.network.view.RoleGuideCategory.EXISTING).map(net.methanium.veiled.network.view.RoleGuideEntryView::role).toList()) {
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
                addRenderableWidget(Button.builder(ClientText.role(role.id()), ignored -> {
                    List<PlayerRoleGuess> next = new ArrayList<>(guesses);
                    next.add(new PlayerRoleGuess(selectedPlayer, role.id()));
                    minecraft.gui.setScreen(new GuessListScreen(backScreen(), ability, next, null));
                }).bounds(width / 2 - 100, y, 200, 20).build());
                y += 22;
            }
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.submit_count", guesses.size()), ignored -> {
            VeiledClientActions.selectGuessList(ability.instanceId(), guesses);
            goBack();
        }).bounds(width / 2 - 100, y, 200, 20).build());
        y += 24;
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> goBack())
            .bounds(width / 2 - 100, y, 200, 20).build());
    }

    @Override
    public void refreshFromView() {
        clearWidgets();
        init();
    }
}
