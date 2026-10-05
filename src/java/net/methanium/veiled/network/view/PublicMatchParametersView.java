package net.methanium.veiled.network.view;

import java.util.List;

public record PublicMatchParametersView(List<PublicRoleRuleView> roleRules,
        List<String> publicHitmanTargetRoleIds) {
    public PublicMatchParametersView {
        roleRules = List.copyOf(roleRules);
        publicHitmanTargetRoleIds = List.copyOf(publicHitmanTargetRoleIds);
    }
    public PublicMatchParametersView() { this(List.of(), List.of()); }
}
