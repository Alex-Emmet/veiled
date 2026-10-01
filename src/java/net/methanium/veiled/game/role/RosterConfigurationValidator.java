package net.methanium.veiled.game.role;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.game.ContentCatalog;

public final class RosterConfigurationValidator {
    public record Issue(String code, String message) {}
    public record Result(List<Issue> issues, Set<String> impossibleRoles, Set<String> guaranteedRoles) {
        public Result {
            issues = List.copyOf(issues);
            impossibleRoles = Set.copyOf(impossibleRoles);
            guaranteedRoles = Set.copyOf(guaranteedRoles);
        }
        public boolean valid() { return issues.isEmpty(); }
    }

    private final ContentCatalog content;
    private final RosterPlanner planner;
    private final RosterInformationSafetyValidator informationSafety;

    public RosterConfigurationValidator(ContentCatalog content, RosterPlanner planner) {
        this.content = content;
        this.planner = planner;
        this.informationSafety = new RosterInformationSafetyValidator(content, planner);
    }

    public Result validate(RosterConfiguration configuration, int playerCount) {
        List<Issue> issues = new ArrayList<>();
        Set<String> rolePool = configuration.possibleRoleIds();
        RosterCounts counts = configuration.publicCounts();
        if (counts.total() != playerCount) issues.add(new Issue("roster.player_count",
            "Configured archetype counts total " + counts.total() + " but the waiting roster contains " + playerCount + " players."));
        if (counts.instigators() == 0) issues.add(new Issue("roster.instigator.required",
            "The current standard win conditions require at least one Instigator."));
        for (String roleId : rolePool.stream().sorted().toList()) {
            if (!content.roles().containsKey(roleId)) issues.add(new Issue("roster.unknown_role", "Unknown role '" + roleId + "'."));
        }
        if (!issues.isEmpty()) return new Result(issues, Set.of(), Set.of());
        if (planner.findAny(configuration, playerCount).isEmpty()) {
            issues.add(new Issue("roster.no_valid_roster", "No legal roster can be produced by this configuration."));
            return new Result(issues, Set.of(), Set.of());
        }
        Set<String> impossible = new LinkedHashSet<>();
        Set<String> guaranteed = new LinkedHashSet<>();
        for (String roleId : rolePool.stream().sorted().toList()) {
            if (planner.findIncluding(configuration, playerCount, roleId).isEmpty()) {
                impossible.add(roleId);
                issues.add(new Issue("roster.impossible." + roleId,
                    "Role '" + roleId + "' is enabled but cannot appear in any legal roster."));
            } else if (planner.findExcluding(configuration, playerCount, roleId).isEmpty()) {
                guaranteed.add(roleId);
                if (!roleId.equals("imp")) {
                    issues.add(new Issue("roster.guaranteed." + roleId,
                        "Role '" + roleId + "' is guaranteed by the public configuration."));
                }
            }
        }
        for (RosterInformationSafetyValidator.Issue issue : informationSafety.validate(configuration, playerCount)) {
            issues.add(new Issue(issue.code(), issue.message()));
        }
        return new Result(issues, impossible, guaranteed);
    }
}
