package net.methanium.veiled.client.hotbar;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.methanium.veiled.network.view.AbilityView;
import net.methanium.veiled.network.view.PlayerGameView;

public final class HotbarActionResolver {
    private HotbarActionResolver() {}

    public static List<HotbarActionBinding> resolve(PlayerGameView view) {
        if (view == null) return List.of();
        List<HotbarActionBinding> result = new ArrayList<>();
        result.add(new HotbarActionBinding(8, new HotbarAction.ToggleHand(), "hotbar.veiled.hand", "hand"));
        List<AbilityView> abilities = view.abilities().stream()
            .filter(AbilityView::manual).filter(AbilityView::hotbarBinding)
            .filter(ability -> ability.availableNow() || ability.selectedTarget() != null)
            .sorted(Comparator.comparing(AbilityView::id)).toList();
        for (int slot = 0; slot < Math.min(8, abilities.size()); slot++) {
            AbilityView ability = abilities.get(slot);
            result.add(new HotbarActionBinding(slot, new HotbarAction.Ability(ability.instanceId()),
                ability.name(), ability.presentationId()));
        }
        return List.copyOf(result);
    }
}
