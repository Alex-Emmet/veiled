package net.methanium.veiled.game.content.role.roster.search;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.game.content.ContentCatalog;

public final class RosterConfigurationValidator {
    public record Issue(String code, List<String> arguments,
            net.methanium.veiled.game.content.role.roster.model.RosterIssueSubject subject) {
        public Issue(String code, String... arguments) {
            this(code, List.of(arguments), net.methanium.veiled.game.content.role.roster.model.RosterIssueSubject.configuration());
        }
        public Issue { arguments = List.copyOf(arguments); java.util.Objects.requireNonNull(subject); }
        public static Issue role(String code, String roleId) {
            return new Issue(code, List.of(roleId), net.methanium.veiled.game.content.role.roster.model.RosterIssueSubject.role(roleId));
        }
    }
    public record Result(List<Issue> issues, Set<String> impossibleRoles, Set<String> guaranteedRoles) {
        public Result {
            issues = List.copyOf(issues);
            impossibleRoles = Set.copyOf(impossibleRoles);
            guaranteedRoles = Set.copyOf(guaranteedRoles);
        }
        public boolean valid() { return issues.isEmpty(); }
    }

    private final ContentCatalog content;
    private final RosterAnalysisService analysis;

    public RosterConfigurationValidator(ContentCatalog content, RosterPlanner planner) {
        this(content, new RosterAnalysisService(planner));
    }

    public RosterConfigurationValidator(ContentCatalog content, RosterAnalysisService analysis) {
        this.content = content;
        this.analysis = analysis;
    }

    public Result validate(RosterConfiguration configuration, int playerCount) {
        List<Issue> issues = new ArrayList<>();
        Set<String> rolePool = configuration.possibleRoleIds();
        RosterCounts counts = configuration.publicCounts();
        if (counts.total() != playerCount) issues.add(new Issue("roster.player_count",
            Integer.toString(counts.total()), Integer.toString(playerCount)));
        if (counts.instigators() == 0) issues.add(new Issue("roster.instigator_required"));
        for (String roleId : rolePool.stream().sorted().toList()) {
            if (!content.roles().containsKey(roleId)) issues.add(Issue.role("roster.unknown_role", roleId));
        }
        if (!issues.isEmpty()) return new Result(issues, Set.of(), Set.of());
        var result = analysis.analyze(configuration, playerCount);
        if (!result.feasible()) {
            issues.add(new Issue("roster.no_valid_roster"));
            return new Result(issues, Set.of(), Set.of());
        }
        result.impossibleRoles().stream().sorted()
            .forEach(roleId -> issues.add(Issue.role("roster.impossible", roleId)));
        return new Result(issues, result.impossibleRoles(), result.guaranteedRoles());
    }

    /**
     * Smallest number of Villager plus Burdener slots that any legal public
     * roster scenario can contain. Returns 0 when no legal roster exists.
     */
    public int minimumVillagerBurdenerSlots(RosterConfiguration configuration, int playerCount) {
        return analysis.publicScenarios(configuration, playerCount).stream()
            .mapToInt(scenario -> scenario.actualCounts().villagers() + scenario.actualCounts().burdeners())
            .min()
            .orElse(0);
    }
}
