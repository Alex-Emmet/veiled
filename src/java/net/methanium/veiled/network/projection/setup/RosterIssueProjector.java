package net.methanium.veiled.network.projection.setup;

import net.methanium.veiled.game.content.role.definition.RoleFamilies;
import net.methanium.veiled.game.content.role.roster.search.RosterConfigurationValidator;
import net.methanium.veiled.network.view.setup.roster.RoleSetupIssueSeverity;
import net.methanium.veiled.network.view.setup.roster.RoleSetupIssueView;

public final class RosterIssueProjector {
    private RosterIssueProjector() {}

    public static RoleSetupIssueView project(RosterConfigurationValidator.Issue issue) {
        return new RoleSetupIssueView(RoleSetupIssueSeverity.ERROR, issue.code(), issue.arguments(),
            issue.subject().roleIds().stream().map(RoleFamilies::publicRoleId).distinct().sorted().toList());
    }
}
