package net.methanium.veiled.game.role.synergy;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.methanium.veiled.game.RoleRuleValues;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.role.RosterPlanner;

/** Diagnostic existence queries only. Never allocates or changes the configured role pool. */
public final class RoleSynergyValidator {
    private final RosterPlanner planner;
    private final RoleSynergyQueries queries;

    public RoleSynergyValidator(RosterPlanner planner, RoleSynergyQueries queries) {
        this.planner = planner;
        this.queries = queries;
    }

    public List<RoleSynergyIssue> analyze(RosterConfiguration configuration, int playerCount) {
        return analyze(configuration, playerCount, null);
    }

    public List<RoleSynergyIssue> analyze(RosterConfiguration configuration, int playerCount, RoleRuleValues rules) {
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.ROSTER_SYNERGY)) {
            if (planner.findAny(configuration, playerCount).isEmpty()) return List.of();
            var context = new RoleSynergyContext(queries.content(), configuration, rules);
            List<RoleSynergyIssue> issues = new ArrayList<>();
            for (var rule : RoleSynergyRules.forContext(context)) {
                String affected = rule.affectedRoleId();
                if (planner.findIncluding(configuration, playerCount, affected).isEmpty()) continue;
                if (!queries.canAppearWithoutAll(configuration, playerCount, affected, rule.producerRoleIds())) continue;
                boolean compatible = queries.canAppearWithAny(configuration, playerCount, affected, rule.producerRoleIds());
                // Only universally predictable public information warrants an information warning.
                if (rule.kind() == RoleSynergyKind.PREDICTABLE_INFORMATION && compatible) continue;
                if (rule.mechanicId().equals("no_other_good") && compatible) continue;
                issues.add(new RoleSynergyIssue(affected, rule.mechanicId(), rule.kind(),
                    compatible ? SynergyCertainty.POSSIBLE : SynergyCertainty.GUARANTEED));
            }
            addThresholds(issues, playerCount,
                role -> planner.findIncluding(configuration, playerCount, role).isPresent());
            addHunterSnitchInteraction(issues, configuration, playerCount);
            return sorted(issues);
        }
    }

    /** Private starting-roster diagnostics. The configuration remains the public registration pool. */
    public List<RoleSynergyIssue> analyzeSelected(RoleRoster roster, RosterConfiguration configuration, RoleRuleValues rules) {
        var context = new RoleSynergyContext(queries.content(), configuration, rules);
        List<RoleSynergyIssue> issues = new ArrayList<>();
        for (var rule : RoleSynergyRules.forContext(context)) {
            if (!roster.containsRole(rule.affectedRoleId())) continue;
            boolean supported = roster.selectedRoles().stream()
                .anyMatch(role -> !role.id().equals(rule.affectedRoleId()) && rule.producerRoleIds().contains(role.id()));
            if (!supported) issues.add(new RoleSynergyIssue(rule.affectedRoleId(), rule.mechanicId(),
                rule.kind(), SynergyCertainty.GUARANTEED));
        }
        addThresholds(issues, roster.selectedRoles().size(), roster::containsRole);
        if (roster.containsRole("hunter") && roster.containsRole("snitch"))
            issues.add(new RoleSynergyIssue("hunter", "hunter_snitch", RoleSynergyKind.INTERACTION_RISK,
                SynergyCertainty.GUARANTEED, List.of("hunter", "snitch")));
        return sorted(issues);
    }

    private void addHunterSnitchInteraction(List<RoleSynergyIssue> issues,
            RosterConfiguration configuration, int playerCount) {
        var possible = configuration.possibleRoleIds();
        if (!possible.contains("hunter") || !possible.contains("snitch")) return;
        var hunter = queries.content().roles().get("hunter");
        var snitch = queries.content().roles().get("snitch");
        if (hunter == null || snitch == null) return;
        if (planner.findWithForcedRoles(configuration, playerCount, List.of(hunter, snitch)).isEmpty()) return;
        boolean snitchOptional = planner.findIncludingExcluding(configuration, playerCount, "hunter", "snitch").isPresent();
        issues.add(new RoleSynergyIssue("hunter", "hunter_snitch", RoleSynergyKind.INTERACTION_RISK,
            snitchOptional ? SynergyCertainty.POSSIBLE : SynergyCertainty.GUARANTEED, List.of("hunter", "snitch")));
    }

    private static void addThresholds(List<RoleSynergyIssue> issues, int playerCount,
            java.util.function.Predicate<String> canAppear) {
        for (var rule : RoleSynergyRules.playerCountRules()) {
            if (playerCount < rule.minimumPlayers() && canAppear.test(rule.roleId())) issues.add(new RoleSynergyIssue(
                rule.roleId(), rule.mechanicId(), RoleSynergyKind.UNUSABLE, SynergyCertainty.GUARANTEED,
                List.of(rule.roleId(), Integer.toString(rule.minimumPlayers()))));
        }
    }

    private static List<RoleSynergyIssue> sorted(List<RoleSynergyIssue> issues) {
        issues.sort(Comparator.comparing(RoleSynergyIssue::roleId).thenComparing(RoleSynergyIssue::code));
        return List.copyOf(issues);
    }
}
