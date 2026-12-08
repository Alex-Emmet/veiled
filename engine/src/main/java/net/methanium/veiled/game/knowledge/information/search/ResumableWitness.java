package net.methanium.veiled.game.knowledge.information.search;

import java.util.Iterator;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;

public final class ResumableWitness {
    private ResumableWitness() {}

    public static <T> ExactWork<Optional<T>> first(
            Iterator<T> candidates,
            Function<T, ExactWork<Boolean>> beginValidation) {
        Objects.requireNonNull(candidates);
        Objects.requireNonNull(beginValidation);
        return new ExactWork.Cancellable<>("Cancelled legal target search") {
            private T candidate;
            private ExactWork<Boolean> validation;
            private Optional<T> result;

            @Override
            protected void cancelPending() {
                if (validation != null) validation.cancel();
                candidate = null;
                validation = null;
            }

            @Override
            protected boolean advanceActive(ResolutionWorkBudget budget) {
                while (result == null) {
                    if (validation == null) {
                        if (!budget.trySpend()) return false;
                        if (!candidates.hasNext()) {
                            result = Optional.empty();
                            break;
                        }
                        candidate = Objects.requireNonNull(candidates.next());
                        validation = Objects.requireNonNull(
                            beginValidation.apply(candidate));
                    }
                    if (!validation.advance(budget)) return false;
                    if (validation.completedValue()) {
                        result = Optional.of(candidate);
                    }
                    candidate = null;
                    validation = null;
                }
                return true;
            }

            @Override
            public Optional<T> completedValue() {
                if (result == null || isCancelled()) {
                    throw new IllegalStateException("Legal target search is incomplete");
                }
                return result;
            }
        };
    }
}
