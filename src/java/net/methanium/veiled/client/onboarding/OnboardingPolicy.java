package net.methanium.veiled.client.onboarding;

import net.methanium.veiled.client.session.ClientNightInput;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.minecraft.client.Minecraft;

final class OnboardingPolicy {
    private OnboardingPolicy() {}

    static boolean requiredInput(PlayerGameView view) {
        return ClientNightInput.from(view).hasRequiredChoice() || view.prompts().stream().anyMatch(prompt -> prompt.canAnswer());
    }

    static boolean allowedDuringRequiredInput(String topic) {
        return switch (topic) {
            case "vote.turn", "meeting.early_end", "prompt.new", "ability.find", "ability.agreement",
                "night.open_inventory", "book.open", "role.read", "role.details", "goal.special", "inventory.seats" -> true;
            default -> topic.startsWith("target.") || topic.startsWith("team.");
        };
    }

    static boolean needsInventoryIntroduction(String topic) {
        return topic.startsWith("ability.") || topic.startsWith("target.");
    }

    static boolean visible(Minecraft client) {
        return client.gui.overlay() == null && client.getWindow().isFocused() && !client.getWindow().isIconified();
    }
}
