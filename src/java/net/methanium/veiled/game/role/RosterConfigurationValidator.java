package net.methanium.veiled.game.role;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.game.ContentCatalog;

public final class RosterConfigurationValidator {
    public record Issue(String code, List<String> arguments) {
        public Issue(String code, String... arguments) { this(code, List.of(arguments)); }
        public Issue { arguments = List.copyOf(arguments); }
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
    private final RosterPlanner planner;

    public RosterConfigurationValidator(ContentCatalog content, RosterPlanner planner) {
        this.content = content;
        this.planner = planner;
    }

    public Result validate(RosterConfiguration configuration, int playerCount) {
        List<Issue> issues = new ArrayList<>();
        Set<String> rolePool = configuration.possibleRoleIds();
        RosterCounts counts = configuration.publicCounts();
        if (counts.total() != playerCount) issues.add(new Issue("roster.player_count",
            Integer.toString(counts.total()), Integer.toString(playerCount)));
        if (counts.instigators() == 0) issues.add(new Issue("roster.instigator_required"));
        for (String roleId : rolePool.stream().sorted().toList()) {
            if (!content.roles().containsKey(roleId)) issues.add(new Issue("roster.unknown_role", roleId));
        }
        if (!issues.isEmpty()) return new Result(issues, Set.of(), Set.of());
        if (planner.findAny(configuration, playerCount).isEmpty()) {
            issues.add(new Issue("roster.no_valid_roster"));
            return new Result(issues, Set.of(), Set.of());
        }
        Set<String> impossible = new LinkedHashSet<>();
        Set<String> guaranteed = new LinkedHashSet<>();
        for (String roleId : rolePool.stream().sorted().toList()) {
            if (planner.findIncluding(configuration, playerCount, roleId).isEmpty()) {
                impossible.add(roleId);
                issues.add(new Issue("roster.impossible", roleId));
            } else if (planner.findExcluding(configuration, playerCount, roleId).isEmpty()) {
                guaranteed.add(roleId);
            }
        }
        return new Result(issues, impossible, guaranteed);
    }

    /**
     * Smallest number of Villager plus Burdener slots that any legal public
     * roster scenario can contain. Returns 0 when no legal roster exists.
     */
    public int minimumVillagerBurdenerSlots(RosterConfiguration configuration, int playerCount) {
        return planner.publicScenarios(configuration, playerCount).stream()
            .mapToInt(scenario -> scenario.actualCounts().villagers() + scenario.actualCounts().burdeners())
            .min()
            .orElse(0);
    }
}
