package net.methanium.veiled.game.presentation;

import java.util.Set;

public record ActionPresentation(String id, Set<InteractionBinding> bindings, int hotbarPriority) {
    public ActionPresentation {
        bindings = Set.copyOf(bindings);
    }

    public boolean menu() { return bindings.contains(InteractionBinding.MENU); }
    public boolean hotbar() { return bindings.contains(InteractionBinding.HOTBAR); }
    public boolean keybind() { return bindings.contains(InteractionBinding.KEYBIND); }
}
