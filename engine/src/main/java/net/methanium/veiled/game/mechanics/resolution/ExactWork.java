package net.methanium.veiled.game.mechanics.resolution;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

public interface ExactWork<T> {
    boolean advance(ResolutionWorkBudget budget);
    T completedValue();
    default void cancel() {}

    static <T> ExactWork<T> completed(T value) {
        return once(() -> value);
    }

    static <T, V> ExactWork<List<V>> sequence(List<T> inputs, Function<T, ExactWork<V>> begin) {
        return new ExactWork<>() {
            private final SegmentedList.Builder<V> values = new SegmentedList.Builder<>();
            private List<V> result;
            private int index;
            private ExactWork<V> current;

            public boolean advance(ResolutionWorkBudget budget) {
                while (index < inputs.size()) {
                    if (current == null) current = begin.apply(inputs.get(index));
                    if (!current.advance(budget)) return false;
                    V value = current.completedValue();
                    if (value != null) values.add(value);
                    current = null;
                    index++;
                }
                return true;
            }

            public List<V> completedValue() {
                if (index != inputs.size()) throw new IllegalStateException("Work batch is incomplete");
                if (result == null) result = values.seal();
                return result;
            }

            public void cancel() {
                if (current != null) current.cancel();
            }
        };
    }

    static <T> ExactWork<T> once(Supplier<T> operation) {
        return new ExactWork<>() {
            private boolean complete;
            private T value;

            public boolean advance(ResolutionWorkBudget budget) {
                if (!complete) {
                    value = operation.get();
                    complete = true;
                }
                return true;
            }

            public T completedValue() {
                if (!complete) throw new IllegalStateException("Work is incomplete");
                return value;
            }
        };
    }

    default <R> ExactWork<R> then(Function<T, ExactWork<R>> next) {
        return new ExactWork<>() {
            private ExactWork<R> continuation;

            public boolean advance(ResolutionWorkBudget budget) {
                if (continuation == null) {
                    if (!ExactWork.this.advance(budget)) return false;
                    continuation = Objects.requireNonNull(next.apply(ExactWork.this.completedValue()));
                }
                return continuation.advance(budget);
            }

            public R completedValue() {
                if (continuation == null) throw new IllegalStateException("Work is incomplete");
                return continuation.completedValue();
            }

            public void cancel() {
                if (continuation == null) ExactWork.this.cancel();
                else continuation.cancel();
            }
        };
    }

    default <R> ExactWork<R> map(Function<T, R> next) {
        return then(value -> once(() -> next.apply(value)));
    }

    default T finish() {
        if (!advance(new ResolutionWorkBudget(Long.MAX_VALUE))) {
            throw new IllegalStateException("Exact work exhausted its synchronous allowance");
        }
        return completedValue();
    }
}
