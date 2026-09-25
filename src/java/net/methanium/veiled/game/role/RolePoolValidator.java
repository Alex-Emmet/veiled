package net.methanium.veiled.game.role;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.game.ContentCatalog;

public final class RolePoolValidator {
    public record Issue(String code, String message) {}

    public record Result(List<Issue> issues) {
        public Result { issues = List.copyOf(issues); }
        public boolean valid() { return issues.isEmpty(); }
    }

    private final ContentCatalog content;

    public RolePoolValidator(ContentCatalog content) {
        this.content = content;
    }

    public Result validate(ArchetypePreset preset, int playerCount, Set<String> rolePool) {
        List<Issue> issues = new ArrayList<>();
        if (!preset.supports(playerCount)) {
            issues.add(new Issue("role_pool.player_count",
                "Preset does not support " + playerCount + " players."));
            return new Result(issues);
        }
        RosterCounts counts = preset.countsFor(playerCount);
        for (RoleArchetype archetype : RoleArchetype.values()) {
            long available = rolePool.stream().map(content::role)
                .filter(role -> role.archetype() == archetype).count();
            int required = counts.get(archetype);
            if (available < required) {
                String name = archetype.name().toLowerCase(java.util.Locale.ROOT);
                issues.add(new Issue("role_pool.insufficient." + name,
                    "Only " + available + " " + archetype + " roles are enabled, while the current preset starts from " + required + "."));
            }
        }
        if (issues.isEmpty()) {
            try {
                RoleRoster roster = new RosterAllocator(content).allocate(java.util.stream.IntStream.range(0, playerCount)
                    .mapToObj(index -> new java.util.UUID(0, index + 1L)).toList(), preset,
                    rolePool, List.of(), new java.util.Random(0));
                List<String> claimErrors = RosterPreflight.validate(preset, roster, rolePool, content);
                if (!claimErrors.isEmpty()) issues.add(new Issue("role_pool.no_valid_roster", claimErrors.get(0)));
            } catch (RuntimeException exception) {
                issues.add(new Issue("role_pool.no_valid_roster", exception.getMessage() == null
                    ? "No valid roster can be produced by the selected role pool." : exception.getMessage()));
            }
        }
        return new Result(issues);
    }
}
