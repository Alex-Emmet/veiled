package net.methanium.veiled.client.screen;

import net.methanium.veiled.network.view.MatchSetupIssueView;
import net.minecraft.network.chat.Component;

public final class MatchSetupIssueText {
    private MatchSetupIssueText() {}
    public static Component message(MatchSetupIssueView issue) {
        if (issue.destination() == net.methanium.veiled.network.view.SetupIssueDestination.MAP_MAINTENANCE)
            return Component.translatable("screen.veiled.setup.admin_maintenance").append(": ").append(
                Component.translatable("validation.veiled." + issue.code(), issue.arguments().toArray()));
        return Component.translatable("validation.veiled." + issue.code(), issue.arguments().toArray());
    }
}
