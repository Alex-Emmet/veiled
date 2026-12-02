package net.methanium.veiled.client.screen.setup.dashboard;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.network.view.setup.room.MatchSetupIssueView;
import net.minecraft.network.chat.Component;

public final class MatchSetupIssueText {
    private MatchSetupIssueText() {}
    public static Component message(MatchSetupIssueView issue) {
        if (issue.code().startsWith("roster.synergy."))
            return net.methanium.veiled.client.setup.SynergyIssueText.message(issue.code(), issue.arguments());
        if (issue.code().startsWith("room.tutorial.") && issue.code().endsWith(".named"))
            return Component.translatable("validation.veiled." + issue.code(), String.join(", ", issue.arguments()));
        if (issue.destination() == net.methanium.veiled.network.view.setup.room.SetupIssueDestination.MAP_MAINTENANCE)
            return Component.translatable("screen.veiled.setup.admin_maintenance").append(": ").append(
                Component.translatable("validation.veiled." + issue.code(), issue.arguments().toArray()));
        return Component.translatable("validation.veiled." + issue.code(), issue.arguments().toArray());
    }
}
