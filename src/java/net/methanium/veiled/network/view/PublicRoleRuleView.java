package net.methanium.veiled.network.view;

import java.util.List;

public record PublicRoleRuleView(String ownerRoleId, String ruleId, List<PublicRuleArgumentView> arguments) {
    public PublicRoleRuleView { arguments = List.copyOf(arguments); }
}
