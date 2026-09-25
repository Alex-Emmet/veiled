package net.methanium.veiled.game.role;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.game.ContentCatalog;

public final class RolePoolValidator {
    public record Issue(String code, String message) {}

    public record Result(List<Issue> issues, Set<String> impossibleRoles, Set<String> guaranteedRoles) {
        public Result {
            issues = List.copyOf(issues);
            impossibleRoles = Collections.unmodifiableSet(new LinkedHashSet<>(impossibleRoles));
            guaranteedRoles = Collections.unmodifiableSet(new LinkedHashSet<>(guaranteedRoles));
        }
        public boolean valid() { return issues.isEmpty(); }
    }

    private final ContentCatalog content;
    private final RosterPlanner planner;

    public RolePoolValidator(ContentCatalog content) {
        this(content, new RosterPlanner(content));
    }

    public RolePoolValidator(ContentCatalog content, RosterPlanner planner) {
        this.content = content;
        this.planner = planner;
    }

    public Result validate(ArchetypePreset preset, int playerCount, Set<String> rolePool) {
        List<Issue> issues = new ArrayList<>();
        if (!preset.supports(playerCount)) {
            issues.add(new Issue("role_pool.player_count",
                "Preset does not support " + playerCount + " players."));
            return new Result(issues, Set.of(), Set.of());
        }
        for (String roleId : rolePool.stream().sorted().toList()) {
            if (!content.roles().containsKey(roleId)) {
                issues.add(new Issue("role_pool.unknown_role", "Unknown role " + roleId + "."));
            }
        }
        if (!issues.isEmpty()) return new Result(issues, Set.of(), Set.of());
        RosterCounts counts = preset.countsFor(playerCount);
        for (RoleArchetype archetype : RoleArchetype.values()) {
            long available = rolePool.stream().map(content::role)
                .filter(role -> role.archetype() == archetype).count();
            if (available < counts.get(archetype)) {
                String name = archetype.name().toLowerCase(java.util.Locale.ROOT);
                issues.add(new Issue("role_pool.insufficient." + name,
                    "Only " + available + " " + archetype + " roles are enabled, while the preset requires "
                        + counts.get(archetype) + "."));
            }
        }
        if (!issues.isEmpty()) return new Result(issues, Set.of(), Set.of());
        if (planner.findAny(preset, playerCount, rolePool).isEmpty()) {
            issues.add(new Issue("role_pool.no_valid_roster",
                "No valid roster can be produced by the selected role pool."));
            return new Result(issues, Set.of(), Set.of());
        }
        Set<String> impossible = new LinkedHashSet<>();
        Set<String> guaranteed = new LinkedHashSet<>();
        for (String roleId : rolePool.stream().sorted().toList()) {
            if (planner.findIncluding(preset, playerCount, rolePool, roleId).isEmpty()) {
                impossible.add(roleId);
                issues.add(new Issue("role_pool.impossible." + roleId,
                    "Role '" + roleId + "' is enabled but cannot appear in any legal roster."));
            } else if (planner.findExcluding(preset, playerCount, rolePool, roleId).isEmpty()) {
                guaranteed.add(roleId);
                issues.add(new Issue("role_pool.guaranteed." + roleId,
                    "Role '" + roleId + "' would be guaranteed to appear. Enable alternative roles."));
            }
        }
        return new Result(issues, impossible, guaranteed);
    }
}
