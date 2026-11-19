package net.methanium.veiled.game.content.role.synergy;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import net.methanium.veiled.game.session.state.RoleRuleValues;
import net.methanium.veiled.game.knowledge.information.registration.PublicRegistrations;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;
import net.methanium.veiled.game.content.role.definition.Team;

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
                issues.add(new RoleSynergyIssue(affected, rule.mechanicId(), rule.kind(),
                    compatible ? SynergyCertainty.POSSIBLE : SynergyCertainty.GUARANTEED));
            }
            addThresholds(issues, playerCount,
                role -> planner.findIncluding(configuration, playerCount, role).isPresent());
            addRoleInteraction(issues, configuration, playerCount, "hunter", "spy", "hunter_spy");
            addRoleInteraction(issues, configuration, playerCount, "hunter", "snitch", "hunter_snitch");
            addRoleInteraction(issues, configuration, playerCount, "hunter", "hostage", "hunter_hostage");
            addEvilInformationWarnings(issues, context,
                role -> planner.findIncluding(configuration, playerCount, role).isPresent(),
                (role, subjects) -> {
                    if (subjects.size() + 1 > playerCount) return false;
                    var constraints = new ArrayList<Predicate<RoleDefinition>>();
                    constraints.add(candidate -> candidate.id().equals(role));
                    constraints.addAll(subjects);
                    while (constraints.size() < playerCount) constraints.add(candidate -> true);
                    return planner.findMatching(configuration, constraints).isPresent();
                });
            addMultiSubjectWarnings(issues, context, configuration, playerCount);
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
        addEvilInformationWarnings(issues, context, roster::containsRole, (role, subjects) -> {
            var candidates = roster.selectedRoles().stream().filter(candidate -> !candidate.id().equals(role)).toList();
            if (subjects.size() == 1) return candidates.stream().anyMatch(subjects.getFirst());
            return candidates.stream().anyMatch(first -> subjects.getFirst().test(first)
                && candidates.stream().anyMatch(second -> !second.id().equals(first.id()) && subjects.getLast().test(second)));
        });
        for (String second : List.of("snitch", "hostage", "spy")) if (roster.containsRole("hunter") && roster.containsRole(second))
            issues.add(new RoleSynergyIssue("hunter", "hunter_" + second, RoleSynergyKind.INTERACTION_RISK,
                SynergyCertainty.GUARANTEED, List.of("hunter", second)));
        return sorted(issues);
    }

    private void addRoleInteraction(List<RoleSynergyIssue> issues, RosterConfiguration configuration,
            int playerCount, String firstId, String secondId, String mechanicId) {
        var possible = configuration.possibleRoleIds();
        if (!possible.contains(firstId) || !possible.contains(secondId)) return;
        var first = queries.content().roles().get(firstId);
        var second = queries.content().roles().get(secondId);
        if (first == null || second == null) return;
        if (planner.findWithForcedRoles(configuration, playerCount, List.of(first, second)).isEmpty()) return;
        boolean optional = planner.findIncludingExcluding(configuration, playerCount, firstId, secondId).isPresent();
        issues.add(new RoleSynergyIssue(firstId, mechanicId, RoleSynergyKind.INTERACTION_RISK,
            optional ? SynergyCertainty.POSSIBLE : SynergyCertainty.GUARANTEED, List.of(firstId, secondId)));
    }

    private static void addThresholds(List<RoleSynergyIssue> issues, int playerCount,
            java.util.function.Predicate<String> canAppear) {
        for (var rule : RoleSynergyRules.playerCountRules()) {
            if (playerCount < rule.minimumPlayers() && canAppear.test(rule.roleId())) issues.add(new RoleSynergyIssue(
                rule.roleId(), rule.mechanicId(), RoleSynergyKind.UNUSABLE, SynergyCertainty.GUARANTEED,
                List.of(rule.roleId(), Integer.toString(rule.minimumPlayers()))));
        }
    }

    private static void addEvilInformationWarnings(List<RoleSynergyIssue> issues, RoleSynergyContext context,
            Predicate<String> canAppear,
            java.util.function.BiPredicate<String, List<Predicate<RoleDefinition>>> canHaveSubjects) {
        var pool = context.publicRolePool();
        Predicate<RoleDefinition> evil = role -> PublicRegistrations.possibleRegistrations(role, pool).stream()
            .anyMatch(identity -> identity.team() == Team.BAD);
        Predicate<RoleDefinition> instigator = role -> role.archetype() == RoleArchetype.INSTIGATOR;
        if (canAppear.test("chef") && !canHaveSubjects.test("chef", List.of(evil, evil)))
            issues.add(new RoleSynergyIssue("chef", "no_evil_pair", RoleSynergyKind.PREDICTABLE_INFORMATION,
                SynergyCertainty.GUARANTEED));
        if (canAppear.test("oracle")
                && !canHaveSubjects.test("oracle", List.of(role -> !instigator.test(role) && evil.test(role)))
                && !canHaveSubjects.test("oracle", List.of(instigator, instigator)))
            issues.add(new RoleSynergyIssue("oracle", "no_dead_evil_subject", RoleSynergyKind.PREDICTABLE_INFORMATION,
                SynergyCertainty.GUARANTEED));
    }

    private void addMultiSubjectWarnings(List<RoleSynergyIssue> issues, RoleSynergyContext context,
            RosterConfiguration configuration, int playerCount) {
        var pool = context.publicRolePool();
        Predicate<RoleDefinition> good = role -> role.team() == Team.GOOD;
        Predicate<RoleDefinition> goodRegistration = role -> PublicRegistrations.possibleRegistrations(role, pool)
            .stream().anyMatch(identity -> identity.team() == Team.GOOD);
        if (planner.findIncluding(configuration, playerCount, "hostess").isPresent()
                && !queries.canHaveDistinctSubjects(configuration, playerCount, "hostess", List.of(good, good)))
            issues.add(new RoleSynergyIssue("hostess", "no_good_neighbour_pair", RoleSynergyKind.UNUSABLE,
                SynergyCertainty.GUARANTEED));
        if (planner.findIncluding(configuration, playerCount, "seamstress").isPresent()
                && !queries.canHaveDistinctSubjects(configuration, playerCount, "seamstress", List.of(
                    role -> PublicRegistrations.possibleRegistrations(role, pool).stream().anyMatch(i -> i.team() == Team.GOOD),
                    role -> PublicRegistrations.possibleRegistrations(role, pool).stream().anyMatch(i -> i.team() == Team.BAD))))
            issues.add(new RoleSynergyIssue("seamstress", "no_different_team_pair", RoleSynergyKind.PREDICTABLE_INFORMATION,
                SynergyCertainty.GUARANTEED));
        if (planner.findIncluding(configuration, playerCount, "fortune_teller").isPresent()
                && !queries.canHaveDistinctSubjects(configuration, playerCount, "fortune_teller", List.of(goodRegistration, role -> true)))
            issues.add(new RoleSynergyIssue("fortune_teller", "no_red_herring", RoleSynergyKind.UNUSABLE,
                SynergyCertainty.GUARANTEED));
    }

    private static List<RoleSynergyIssue> sorted(List<RoleSynergyIssue> issues) {
        issues.sort(Comparator.comparing(RoleSynergyIssue::roleId).thenComparing(RoleSynergyIssue::code));
        return List.copyOf(issues);
    }
}
