package net.methanium.veiled.network.projection.reference;

import java.util.List;
import net.methanium.veiled.game.content.description.PublicRoleRule;
import net.methanium.veiled.game.content.description.PublicRuleArgument;
import net.methanium.veiled.network.view.reference.PublicRoleRuleView;
import net.methanium.veiled.network.view.reference.PublicRuleArgumentView;

public final class PublicRuleProjector {
    private PublicRuleProjector() {}

    public static List<PublicRoleRuleView> project(List<PublicRoleRule> rules) {
        return rules.stream().map(PublicRuleProjector::project).toList();
    }

    public static PublicRoleRuleView project(PublicRoleRule rule) {
        return new PublicRoleRuleView(rule.ownerRoleId(), rule.ruleId(),
            rule.arguments().stream().map(PublicRuleProjector::argument).toList());
    }

    private static PublicRuleArgumentView argument(PublicRuleArgument argument) {
        return switch (argument) {
            case PublicRuleArgument.NumberValue value -> PublicRuleArgumentView.number(value.name(), value.value());
            case PublicRuleArgument.RoleValue value -> PublicRuleArgumentView.role(value.name(), value.roleId());
            case PublicRuleArgument.TranslationValue value -> PublicRuleArgumentView.translation(value.name(), value.translationKey());
        };
    }
}
