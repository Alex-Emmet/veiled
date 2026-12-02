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
        return new Filter<>(source, predicate, ignored -> ExactWork.completed(null), true);
    }

    public static <T, R> ExactWork<List<R>> filter(Iterator<T> source, Function<T, ExactWork<Boolean>> predicate,
            Function<T, R> project) {
        return collect(visitor -> visit(source, predicate, project, visitor));
    }

    public static <T> ExactWork<List<T>> collect(Function<Function<T, ExactWork<Void>>, ExactWork<Void>> beginVisit) {
        return new ExactWork<>() {
            private SegmentedList.Builder<T> values = new SegmentedList.Builder<>();
            private ExactWork<Void> visit = beginVisit.apply(value -> {
                values.add(value);
                return ExactWork.completed(null);
            });
            private List<T> result;

            @Override
            public boolean advance(ResolutionWorkBudget budget) {
                if (visit == null) {
                    if (result == null) throw new IllegalStateException("Cancelled domain collection");
                    return true;
                }
                if (!visit.advance(budget) || !budget.trySpend()) return false;
                result = values.seal();
                values = null;
                visit = null;
                return true;
            }

            @Override
            public List<T> completedValue() {
                if (result == null) throw new IllegalStateException("Domain collection is incomplete");
                return result;
            }

            @Override
            public void cancel() {
                if (visit != null) visit.cancel();
                visit = null;
                values = null;
                result = null;
            }
        };
    }

    public static <T> ExactWork<Void> visit(Iterator<T> source, Function<T, ExactWork<Void>> visitor) {
        return new Filter<>(source, ignored -> ExactWork.completed(true), visitor, false).map(ignored -> null);
    }

    public static <T, R> ExactWork<Void> visit(Iterator<T> source, Function<T, ExactWork<Boolean>> predicate,
            Function<T, R> project, Function<R, ExactWork<Void>> visitor) {
        return new Filter<>(source, predicate, candidate -> visitor.apply(project.apply(candidate)), false).map(ignored -> null);
    }

    private static final class Filter<T> extends ExactWork.Cancellable<Boolean> {
        private final Iterator<T> source;
        private final Function<T, ExactWork<Boolean>> predicate;
        private final Function<T, ExactWork<Void>> visitor;
        private final boolean stopAtFirst;
        private T candidate;
        private ExactWork<Boolean> check;
        private ExactWork<Void> visit;
        private boolean accepted;
        private boolean complete;

        private Filter(Iterator<T> source, Function<T, ExactWork<Boolean>> predicate,
                Function<T, ExactWork<Void>> visitor, boolean stopAtFirst) {
            super("Cancelled domain search");
            this.source = Objects.requireNonNull(source);
            this.predicate = Objects.requireNonNull(predicate);
            this.visitor = Objects.requireNonNull(visitor);
            this.stopAtFirst = stopAtFirst;
        }

        @Override
        protected boolean advanceActive(ResolutionWorkBudget budget) {
            while (!complete) {
                if (visit != null) {
                    if (!visit.advance(budget)) return false;
                    visit = null;
                    if (stopAtFirst) break;
                }
                if (check == null) {
                    if (!budget.trySpend()) return false;
                    if (!source.hasNext()) break;
                    candidate = source.next();
                    check = Objects.requireNonNull(predicate.apply(candidate));
                }
                if (!check.advance(budget)) return false;
                if (check.completedValue()) {
                    if (!budget.trySpend()) return false;
                    accepted = true;
                    visit = Objects.requireNonNull(visitor.apply(candidate));
                }
                candidate = null;
                check = null;
            }
            complete = true;
            return true;
        }

        @Override
        public Boolean completedValue() {
            if (!complete || isCancelled()) throw new IllegalStateException("Domain search is incomplete");
            return accepted;
        }

        @Override
        protected void cancelPending() {
            if (check != null) check.cancel();
            if (visit != null) visit.cancel();
            check = null;
            visit = null;
            candidate = null;
        }
    }
}
