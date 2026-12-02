package net.methanium.veiled.game.knowledge.information.domain;

import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.Function;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;

public final class LookoutTriples<T> implements ExactWork<List<T>> {
    private final ExactWork<List<T>> enumeration;

    public LookoutTriples(List<LookoutInputs.RoleIdentity> roles, Set<String> possible,
            Function<List<String>, Collection<T>> expand) {
        enumeration = DomainSearch.collect(visitor -> visit(roles, possible, triple ->
            DomainSearch.visit(expand.apply(triple).iterator(), visitor)));
    }

    static ExactWork<Void> visit(List<LookoutInputs.RoleIdentity> roles, Set<String> possible,
            Function<List<String>, ExactWork<Void>> visitor) {
        var ids = List.copyOf(roles);
        var targets = Set.copyOf(possible);
        var triples = new Iterator<List<LookoutInputs.RoleIdentity>>() {
            private int first;
            private int second = 1;
            private int third = 2;

            @Override
            public boolean hasNext() {
                return first < ids.size() - 2;
            }

            @Override
            public List<LookoutInputs.RoleIdentity> next() {
                if (!hasNext()) throw new NoSuchElementException();
                var triple = List.of(ids.get(first), ids.get(second), ids.get(third));
                if (++third == ids.size()) {
                    if (++second == ids.size() - 1) second = ++first + 1;
                    third = second + 1;
                }
                return triple;
            }
        };
        return DomainSearch.visit(triples, triple -> ExactWork.completed(
            triple.stream().anyMatch(role -> role.team() == Team.GOOD)
                    && triple.stream().anyMatch(role -> role.team() == Team.BAD)
                    && triple.stream().anyMatch(role -> targets.contains(role.id()))),
            triple -> triple.stream().map(LookoutInputs.RoleIdentity::id).toList(), visitor);
    }

    @Override
    public boolean advance(ResolutionWorkBudget budget) {
        return enumeration.advance(budget);
    }

    @Override
    public List<T> completedValue() {
        return enumeration.completedValue();
    }

    @Override
    public void cancel() {
        enumeration.cancel();
    }
}
