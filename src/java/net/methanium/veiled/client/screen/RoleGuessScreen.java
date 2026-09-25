package net.methanium.veiled.client.screen;

import java.util.UUID;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.ClientText;
import net.methanium.veiled.client.VeiledClientActions;
import net.methanium.veiled.network.view.AbilityView;

public final class RoleGuessScreen extends VeiledSubScreen {
    private final AbilityView ability;
    private final UUID player;

    public RoleGuessScreen(Screen back, AbilityView ability) {
        this(back, ability, null);
    }

    private RoleGuessScreen(Screen back, AbilityView ability, UUID player) {
        super(back, ClientText.ability(ability.id()));
        this.ability = ability;
        this.player = player;
    }

    @Override
    protected void init() {
        int y = 35;
        var view = ClientGameState.view();
        if (view != null && player == null) {
            for (var target : view.players()) {
                if (ability.targetSpec().livingOnly() && !target.alive()) continue;
                if (!ability.targetSpec().allowSelf() && target.id().equals(view.selfId())) continue;
                addRenderableWidget(Button.builder(Component.literal(target.name()), ignored ->
                    minecraft.gui.setScreen(new RoleGuessScreen(backScreen(), ability, target.id()))
                ).bounds(width / 2 - 100, y, 200, 20).build());
                y += 24;
            }
        } else if (view != null) {
            addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back_to_players"), ignored ->
                minecraft.gui.setScreen(new RoleGuessScreen(backScreen(), ability))
            ).bounds(width / 2 - 100, y, 200, 20).build());
            y += 24;
<<<<<<< HEAD
            for (var role : view.roleGuide().stream()
                    .filter(net.methanium.veiled.network.view.RoleGuideEntryView::guessable)
                    .map(net.methanium.veiled.network.view.RoleGuideEntryView::role).toList()) {
=======
            for (var role : view.roleGuide().stream().filter(entry -> entry.category() != net.methanium.veiled.network.view.RoleGuideCategory.EXISTING).map(net.methanium.veiled.network.view.RoleGuideEntryView::role).toList()) {
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
                addRenderableWidget(Button.builder(ClientText.role(role.id()), ignored -> {
                    VeiledClientActions.selectRoleGuess(ability.instanceId(), player, role.id());
                    goBack();
                }).bounds(width / 2 - 100, y, 200, 20).build());
                y += 24;
            }
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"),
            ignored -> goBack())
            .bounds(width / 2 - 100, y, 200, 20).build());
    }

    @Override
    public void refreshFromView() {
        clearWidgets();
        init();
    }
}
