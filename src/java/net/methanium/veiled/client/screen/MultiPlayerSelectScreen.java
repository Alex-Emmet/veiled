package net.methanium.veiled.client.screen;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.ClientAbilityLookup;
import net.methanium.veiled.client.VeiledClientActions;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.network.payload.ClearAbilitySelectionPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public final class MultiPlayerSelectScreen extends Screen implements LiveVeiledScreen {
    private final Screen back;
    private final UUID abilityInstance;
    private final LinkedHashSet<UUID> selected = new LinkedHashSet<>();
    private Button submit;
    private Button clear;

    public MultiPlayerSelectScreen(Screen back, net.methanium.veiled.network.view.AbilityView ability) {
        super(Component.translatable("screen.veiled.player_select"));
        this.back = back;
        this.abilityInstance = ability.instanceId();
        if (ability.selectedTarget() != null) selected.addAll(ability.selectedTarget().players());
    }

    @Override
    protected void init() {
        var ability = ClientAbilityLookup.find(abilityInstance).orElse(null);
        if (ability == null) {
            minecraft.gui.setScreen(back);
            return;
        }

        var view = ClientGameState.view();
        TargetSpec spec = ability.targetSpec();
        boolean selectionLocked = ability.selectionLocked();
        if (selectionLocked && ability.selectedTarget() != null) {
            selected.clear();
            selected.addAll(ability.selectedTarget().players());
        }

        int y = 30;
        if (view != null) {
            for (var player : view.players()) {
                if (!selectable(view, player, spec)) continue;
                UUID id = player.id();
                Button button = Button.builder(label(player.name(), id), clicked -> toggle(id, clicked))
                    .bounds(width / 2 - 100, y, 200, 20).build();
                button.active = !selectionLocked;
                addRenderableWidget(button);
                y += 22;
            }
        }
        submit = Button.builder(Component.translatable("gui.veiled.submit"), clicked -> submit())
            .bounds(width / 2 - 100, y, 200, 20).build();
        addRenderableWidget(submit);
        y += 24;
        clear = Button.builder(Component.translatable("gui.veiled.clear_selection"), clicked -> clear())
            .bounds(width / 2 - 100, y, 200, 20).build();
        clear.active = !selectionLocked && ClientGameState.view() != null
            && ClientGameState.view().abilities().stream()
                .filter(value -> value.instanceId().equals(abilityInstance))
                .anyMatch(value -> value.selectedTarget() != null);
        addRenderableWidget(clear);
        y += 24;
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), clicked -> minecraft.gui.setScreen(back))
            .bounds(width / 2 - 100, y, 200, 20).build());
        updateSubmit(spec, selectionLocked);
    }

    private boolean selectable(net.methanium.veiled.network.view.PlayerGameView view,
            net.methanium.veiled.network.view.PlayerPublicView player,
            TargetSpec spec) {
        return (!spec.livingOnly() || player.alive()) && (spec.allowSelf() || !player.id().equals(view.selfId()));
    }

    private void toggle(UUID id, Button button) {
        var ability = ClientAbilityLookup.find(abilityInstance).orElse(null);
        if (ability == null || ability.selectionLocked()) {
            return;
        }

        if (selected.contains(id)) selected.remove(id);
        else if (selected.size() < ability.targetSpec().maximumPlayers()) selected.add(id);
        button.setMessage(label(ClientGameState.view().players().stream()
            .filter(player -> player.id().equals(id)).findFirst().orElseThrow().name(), id));
        updateSubmit(ability.targetSpec(), ability.selectionLocked());
    }

    private Component label(String name, UUID id) {
        return Component.literal((selected.contains(id) ? "[x] " : "[ ] ") + name);
    }

    private void updateSubmit(TargetSpec spec, boolean selectionLocked) {
        if (submit != null) {
            submit.active = !selectionLocked && selected.size() >= spec.minimumPlayers()
                && selected.size() <= spec.maximumPlayers();
        }
    }

    private void submit() {
        VeiledClientActions.selectAbility(abilityInstance, new AbilityTarget.PlayerListTarget(List.copyOf(selected)));
        minecraft.gui.setScreen(back);
    }

    private void clear() {
        ClientPlayNetworking.send(new ClearAbilitySelectionPayload(abilityInstance));
        minecraft.gui.setScreen(back);
    }

    @Override
    public void refreshFromView() {
        clearWidgets();
        init();
    }
}
