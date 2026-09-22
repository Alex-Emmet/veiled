package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import java.util.UUID;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.VeiledClientActions;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.network.payload.NominatePayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public final class PlayerSelectScreen
        extends Screen implements LiveVeiledScreen {

    private final Screen back;
    private final UUID abilityInstance;
    private final boolean nomination;

    public PlayerSelectScreen(
        Screen back
    ) {
        this(back, null, true);
    }

    public PlayerSelectScreen(
        Screen back,
        UUID abilityInstance,
        boolean nomination
    ) {
        super(
            Component.translatable(
                "screen.veiled.player_select"
            )
        );

        this.back = back;
        this.abilityInstance = abilityInstance;
        this.nomination = nomination;
    }

    @Override
    protected void init() {
        int y = 35;
        var view = ClientGameState.view();
        if (view != null) {
            for (var player : view.players()) {
                if (!nomination && !player.alive()) continue;
                if (!nomination && !selectable(view, player)) continue;
                if (!nomination && view.abilities().stream()
                        .filter(value -> value.instanceId().equals(abilityInstance))
                        .anyMatch(value -> value.selectionLocked())) continue;
                addRenderableWidget(Button.builder(Component.literal(player.name()), button -> {
                    if (nomination) {
                        ClientPlayNetworking.send(new NominatePayload(player.id()));
                    } else {
                        VeiledClientActions.selectAbility(abilityInstance, new AbilityTarget.PlayerTarget(player.id()));
                    }
                    minecraft.gui.setScreen(back);
                }).bounds(width / 2 - 100, y, 200, 20).build());
                y += 25;
            }
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), button -> minecraft.gui.setScreen(back))
            .bounds(width / 2 - 100, y, 200, 20).build());
    }

    private boolean selectable(net.methanium.veiled.network.view.PlayerGameView view,
            net.methanium.veiled.network.view.PlayerPublicView player) {
        var ability = view.abilities().stream().filter(value -> value.instanceId().equals(abilityInstance)).findFirst();
        return ability.isEmpty() || ability.get().targetSpec().allowSelf() || !player.id().equals(view.selfId());
    }

    @Override
    public void refreshFromView() {
        clearWidgets();
        init();
    }
}
