package net.methanium.veiled.game.mechanics.resolution;

import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

public interface ExactWork<T> {
    boolean advance(ResolutionWorkBudget budget);
    T completedValue();
    default void cancel() {}

    static <T> ExactWork<T> completed(T value) {
        return new ExactWork<>() {
            public boolean advance(ResolutionWorkBudget budget) { return true; }

            public T completedValue() { return value; }
        };
    }

    static <T, V> ExactWork<List<V>> sequence(List<T> inputs, Function<T, ExactWork<V>> begin) {
        return new ExactWork<>() {
            private final SegmentedList.Builder<V> values = new SegmentedList.Builder<>();
            private List<V> result;
            private int index;
            private ExactWork<V> current;
            private boolean childComplete;

            public boolean advance(ResolutionWorkBudget budget) {
                if (result != null) return true;
                while (index < inputs.size()) {
                    if (current == null) {
                        if (!budget.trySpend()) return false;
                        current = Objects.requireNonNull(begin.apply(inputs.get(index)));
                    }
                    if (!childComplete) {
                        if (!current.advance(budget)) return false;
                        childComplete = true;
                    }
                    if (!budget.trySpend()) return false;
                    V value = current.completedValue();
                    if (value != null) values.add(value);
                    current = null;
                    childComplete = false;
                    index++;
                }
                result = values.seal();
                return true;
            }

            public List<V> completedValue() {
                if (result == null) throw new IllegalStateException("Work batch is incomplete");
                return result;
            }

            public void cancel() {
                if (current != null) current.cancel();
            }
        };
    }

    static <T> ExactWork<Void> forEach(Iterable<T> inputs, Consumer<T> operation) {
        return new Cancellable<>("Work was cancelled") {
            private final java.util.Iterator<T> cursor = inputs.iterator();
            private boolean complete;

            @Override
            protected boolean advanceActive(ResolutionWorkBudget budget) {
                while (cursor.hasNext()) {
                    if (!budget.trySpend()) return false;
                    operation.accept(cursor.next());
                }
                complete = true;
                return true;
            }

            @Override
            public Void completedValue() {
                if (!complete) throw new IllegalStateException("Work is incomplete");
                return null;
            }
        };
    }

    static <T> ExactWork<T> stepped(BooleanSupplier step, Supplier<T> value, String incompleteMessage) {
        return new ExactWork<>() {
            private boolean complete;

            @Override
            public boolean advance(ResolutionWorkBudget budget) {
                while (!complete && budget.trySpend()) complete = step.getAsBoolean();
                return complete;
            }

            @Override
            public T completedValue() {
                if (!complete) throw new IllegalStateException(incompleteMessage);
                return value.get();
            }
        };
    }

    static boolean advanceOrCancel(BooleanSupplier advance, Runnable cancel) {
        try {
            return advance.getAsBoolean();
        } catch (RuntimeException | Error failure) {
            cancel.run();
            throw failure;
        }
    }

    abstract class Cancellable<T> implements ExactWork<T> {
        private final String cancelledMessage;
        private boolean cancelled;

        protected Cancellable(String cancelledMessage) {
            this.cancelledMessage = cancelledMessage;
        }

        @Override
        public final boolean advance(ResolutionWorkBudget budget) {
            if (cancelled) throw new IllegalStateException(cancelledMessage);
            return advanceActive(budget);
        }

        protected abstract boolean advanceActive(ResolutionWorkBudget budget);

        protected final boolean isCancelled() {
            return cancelled;
        }

        @Override
        public final void cancel() {
            if (cancelledMessage == null || !shouldCancel()) return;
            cancelled = true;
            cancelPending();
        }

        protected boolean shouldCancel() {
            return true;
        }

        protected void cancelPending() {}
    }

    abstract class Capture<T> extends Cancellable<T> {
        private final String incompleteMessage;
        private T result;

        protected Capture(String incompleteMessage) {
            this(null, incompleteMessage);
        }

        protected Capture(String cancelledMessage, String incompleteMessage) {
            super(cancelledMessage);
            this.incompleteMessage = incompleteMessage;
        }

        @Override
        protected final boolean advanceActive(ResolutionWorkBudget budget) {
            if (result == null) result = capture(budget);
            return result != null;
        }

        // A null result leaves the capture pending.
        protected abstract T capture(ResolutionWorkBudget budget);

        @Override
        public final T completedValue() {
            if (result == null) throw new IllegalStateException(incompleteMessage);
            return result;
        }

        protected final void forgetResult() {
            result = null;
        }
    }

    static <T> ExactWork<T> once(Supplier<T> operation) {
        return new ExactWork<>() {
            private boolean complete;
            private boolean running;
            private T value;
            private Throwable failure;

            public boolean advance(ResolutionWorkBudget budget) {
                if (complete) return true;
                if (failure instanceof RuntimeException cause) throw cause;
                if (failure instanceof Error cause) throw cause;
                if (running) throw new IllegalStateException("Reentrant ExactWork advance");
                if (!budget.trySpend()) return false;
                running = true;
                try {
                    value = operation.get();
                    complete = true;
                    return true;
                } catch (RuntimeException | Error cause) {
                    failure = cause;
                    throw cause;
                } finally {
                    running = false;
                }
            }

            public T completedValue() {
                if (!complete) throw new IllegalStateException("Work is incomplete");
                return value;
            }
        };
    }

    default <R> ExactWork<R> then(Function<T, ExactWork<R>> next) {
        return new ExactWork<>() {
            private ExactWork<ExactWork<R>> begin = once(() ->
                Objects.requireNonNull(next.apply(ExactWork.this.completedValue())));
            private ExactWork<R> continuation;
            private boolean firstComplete;
            private boolean complete;

            public boolean advance(ResolutionWorkBudget budget) {
                if (complete) return true;
                if (!firstComplete) {
                    if (!ExactWork.this.advance(budget)) return false;
                    firstComplete = true;
                }
                if (begin != null) {
                    if (!begin.advance(budget)) return false;
                    continuation = begin.completedValue();
                    begin = null;
                }
                complete = continuation.advance(budget);
                return complete;
            }

            public R completedValue() {
                if (!complete) throw new IllegalStateException("Work is incomplete");
                return continuation.completedValue();
            }

            public void cancel() {
                if (continuation == null) ExactWork.this.cancel();
                else continuation.cancel();
            }
        };
    }

    default <R> ExactWork<R> map(Function<T, R> next) {
        return then(value -> completed(next.apply(value)));
    }

    default T finishBlocking() {
        if (!advance(ResolutionWorkBudget.synchronous())) {
            throw new IllegalStateException("Exact work exhausted its synchronous allowance");
        }
        return completedValue();
    }

    @Deprecated
    default T finish() {
        return finishBlocking();
    }
}
