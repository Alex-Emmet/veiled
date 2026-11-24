package net.methanium.veiled.game.knowledge.information.search;

import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.mechanics.resolution.SegmentedList;

public final class DomainSearch {
    private DomainSearch() {}

    public static <T> ExactWork<Boolean> any(Iterator<T> source, Function<T, ExactWork<Boolean>> predicate) {
        return new Filter<>(source, predicate, candidate -> candidate, true).map(accepted -> !accepted.isEmpty());
    }

    public static <T, R> ExactWork<List<R>> filter(Iterator<T> source, Function<T, ExactWork<Boolean>> predicate,
            Function<T, R> project) {
        return new Filter<>(source, predicate, project, false);
    }

    // Spends one operation before each candidate and retains the pending predicate across slices.
    private static final class Filter<T, R> implements ExactWork<List<R>> {
        private final Iterator<T> source;
        private final Function<T, ExactWork<Boolean>> predicate;
        private final Function<T, R> project;
        private final boolean stopAtFirst;
        private SegmentedList.Builder<R> accepted = new SegmentedList.Builder<>();
        private T candidate;
        private ExactWork<Boolean> pending;
        private List<R> result;
        private boolean cancelled;

        private Filter(Iterator<T> source, Function<T, ExactWork<Boolean>> predicate, Function<T, R> project, boolean stopAtFirst) {
            this.source = Objects.requireNonNull(source);
            this.predicate = Objects.requireNonNull(predicate);
            this.project = Objects.requireNonNull(project);
            this.stopAtFirst = stopAtFirst;
        }

        @Override
        public boolean advance(ResolutionWorkBudget budget) {
            if (cancelled) throw new IllegalStateException("Cancelled domain search");
            while (result == null) {
                if (pending == null) {
                    if (!source.hasNext()) break;
                    if (!budget.trySpend()) return false;
                    candidate = source.next();
                    pending = Objects.requireNonNull(predicate.apply(candidate));
                }
                if (!pending.advance(budget)) return false;
                if (pending.completedValue()) accepted.add(Objects.requireNonNull(project.apply(candidate)));
                candidate = null;
                pending = null;
                if (stopAtFirst && !accepted.isEmpty()) break;
            }
            if (result == null) {
                result = accepted.seal();
                accepted = null;
            }
            return true;
        }

        @Override
        public List<R> completedValue() {
            if (result == null || cancelled) throw new IllegalStateException("Domain search is incomplete");
            return result;
        }

        @Override
        public void cancel() {
            cancelled = true;
            if (pending != null) pending.cancel();
            pending = null;
            candidate = null;
            accepted = null;
            result = null;
        }
    }
}
