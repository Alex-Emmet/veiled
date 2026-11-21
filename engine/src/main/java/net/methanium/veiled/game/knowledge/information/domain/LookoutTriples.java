package net.methanium.veiled.game.knowledge.information.domain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;

public final class LookoutTriples<T> implements ExactWork<List<T>> {
    private final List<LookoutInputs.RoleIdentity> roles;
    private final Set<String> possible;
    private final Function<List<String>, Collection<T>> expand;
    private final List<T> values = new ArrayList<>();
    private int first;
    private int second = 1;
    private int third = 2;
    private List<T> result;

    public LookoutTriples(List<LookoutInputs.RoleIdentity> roles, Set<String> possible,
            Function<List<String>, Collection<T>> expand) {
        this.roles = List.copyOf(roles);
        this.possible = Set.copyOf(possible);
        this.expand = expand;
    }

    @Override
    public boolean advance(ResolutionWorkBudget budget) {
        if (result != null) return true;
        while (first < roles.size() - 2) {
            if (!budget.trySpend()) return false;
            var triple = List.of(roles.get(first), roles.get(second), roles.get(third));
            if (triple.stream().anyMatch(role -> role.team() == Team.GOOD)
                    && triple.stream().anyMatch(role -> role.team() == Team.BAD)
                    && triple.stream().anyMatch(role -> possible.contains(role.id()))) {
                values.addAll(expand.apply(triple.stream().map(LookoutInputs.RoleIdentity::id).toList()));
            }
            if (++third == roles.size()) {
                if (++second == roles.size() - 1) second = ++first + 1;
                third = second + 1;
            }
        }
        result = java.util.Collections.unmodifiableList(values);
        return true;
    }

    @Override
    public List<T> completedValue() {
        if (result == null) throw new IllegalStateException("Lookout triples are incomplete");
        return result;
    }
}
