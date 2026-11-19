package net.methanium.veiled.client.setup;

import net.methanium.veiled.client.presentation.*;

import net.methanium.veiled.client.*;

import net.methanium.veiled.network.view.setup.roster.RoleSetupIssueView;
import net.minecraft.network.chat.Component;

public final class RoleSetupIssueText {
    private RoleSetupIssueText() {}

    public static Component message(RoleSetupIssueView issue) {
        if (issue.code().startsWith("roster.synergy.")) return SynergyIssueText.message(issue.code(), issue.arguments());
        Object[] arguments = issue.arguments().toArray();
        if ((issue.code().equals("roster.unknown_role") || issue.code().equals("roster.impossible"))
                && arguments.length > 0) arguments[0] = ClientText.role(issue.arguments().getFirst());
        return Component.translatable("validation.veiled." + issue.code(), arguments);
    }
}
