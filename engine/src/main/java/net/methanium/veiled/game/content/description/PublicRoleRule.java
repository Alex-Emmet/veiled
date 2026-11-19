package net.methanium.veiled.game.content.description;

import java.util.List;
import java.util.Objects;

public record PublicRoleRule(String ownerRoleId, String ruleId, List<PublicRuleArgument> arguments) {
    public PublicRoleRule {
        Objects.requireNonNull(ownerRoleId);
        Objects.requireNonNull(ruleId);
        arguments = List.copyOf(arguments);
    }
}
