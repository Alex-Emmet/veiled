package net.methanium.veiled.game.knowledge.information.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;

public final class PreparedCandidatePages {
    private PreparedCandidatePages() {}

    static ExactWork<InformationCandidateSet> beginPreparation(InformationCandidateStore store, InformationValue truth,
            Function<Function<InformationValue, ExactWork<Void>>, ExactWork<Void>> enumerate) {
        return new PageEnumeration<InformationCandidateSet>(
                "Candidate preparation is incomplete", "Candidate preparation was cancelled", false) {
            private InformationCandidateStore.Writer writer;
            private int count;
            private boolean truthPresent;

            @Override
            ExactWork<Void> append(InformationValue value) {
                Objects.requireNonNull(value);
                if (value.type() != truth.type()) throw new IllegalStateException("Information domain contains mixed value types");
                if (!truthPresent) truthPresent = truth.equals(value);
                if (count == Integer.MAX_VALUE) throw new IllegalStateException("Information candidate store exceeds its ordinal capacity");
                count++;

                if (!full()) {
                    page.add(value);
                    return ExactWork.completed(null);
                }
                if (writer == null) writer = store.open();
                return writer.append(takePage()).map(ignored -> {
                    page.add(value);
                    return null;
                });
            }

            @Override
            ExactWork<Void> beginTail() {
                if (count == 0) throw new IllegalStateException("Information domain contains no values");
                if (!truthPresent) throw new IllegalStateException("Information domain excludes truth");
                return writer == null ? null : writer.append(takePage());
            }

            @Override
            InformationCandidateSet finishPages() {
                var candidates = writer == null ? new InformationCandidateSet(page)
                    : InformationCandidateSet.paged(count, writer.seal());
                writer = null;
                return candidates;
            }

            @Override
            void releasePages() {
                if (writer != null) writer.cancel();
                writer = null;
            }
        }.start(enumerate);
    }

    public static ExactWork<Void> beginDistinct(InformationCandidateStore store, Function<InformationValue, ExactWork<Void>> visitor,
            Function<Function<InformationValue, ExactWork<Void>>, ExactWork<Void>> enumerate) {
        return new PageEnumeration<Void>(
                "Grimoire candidate enumeration is incomplete", "Cancelled Grimoire candidate enumeration", true) {
            private InformationCandidateStore.UniqueValues seen;

            @Override
            ExactWork<Void> append(InformationValue value) {
                page.add(value);
                return full() ? flush() : ExactWork.completed(null);
            }

            private ExactWork<Void> flush() {
                if (seen == null) seen = store.openUniqueValues();
                return seen.beginFilter(takePage()).then(values -> DomainSearch.visit(values.iterator(), visitor));
            }

            @Override
            ExactWork<Void> beginTail() {
                return page.isEmpty() ? null : flush();
            }

            @Override
            Void finishPages() {
                releasePages();
                return null;
            }

            @Override
            void releasePages() {
                if (seen != null) seen.close();
                seen = null;
            }
        }.start(enumerate);
    }

    private abstract static class PageEnumeration<T> extends ExactWork.Cancellable<T> {
        private final String incompleteMessage;
        private final boolean spendBeforeTail;
        List<InformationValue> page = new ArrayList<>(InformationCandidateSet.PAGE_SIZE);
        private ExactWork<Void> enumeration;
        private ExactWork<Void> tail;
        private T result;
        private boolean enumerated;
        private boolean complete;

        PageEnumeration(String incompleteMessage, String cancelledMessage, boolean spendBeforeTail) {
            super(cancelledMessage);
            this.incompleteMessage = incompleteMessage;
            this.spendBeforeTail = spendBeforeTail;
        }

        final ExactWork<T> start(Function<Function<InformationValue, ExactWork<Void>>, ExactWork<Void>> enumerate) {
            enumeration = enumerate.apply(this::append);
            return this;
        }

        abstract ExactWork<Void> append(InformationValue value);

        abstract ExactWork<Void> beginTail();

        abstract T finishPages();

        abstract void releasePages();

        final boolean full() {
            return page.size() == InformationCandidateSet.PAGE_SIZE;
        }

        final List<InformationValue> takePage() {
            var buffered = List.copyOf(page);
            page.clear();
            return buffered;
        }

        @Override
        protected final boolean advanceActive(ResolutionWorkBudget budget) {
            if (complete) return true;
            return ExactWork.advanceOrCancel(() -> advancePages(budget), this::cancel);
        }

        private boolean advancePages(ResolutionWorkBudget budget) {
            if (!enumerated) {
                if (!enumeration.advance(budget) || spendBeforeTail && !budget.trySpend()) return false;
                tail = beginTail();
                enumerated = true;
            }
            if (tail != null && !tail.advance(budget)) return false;
            if (!spendBeforeTail && !budget.trySpend()) return false;
            if (spendBeforeTail) tail = null;
            result = finishPages();
            tail = null;
            complete = true;
            page = null;
            return true;
        }

        @Override
        public final T completedValue() {
            if (!complete) throw new IllegalStateException(incompleteMessage);
            return result;
        }

        @Override
        protected final boolean shouldCancel() {
            return !complete && !isCancelled();
        }

        @Override
        protected final void cancelPending() {
            enumeration.cancel();
            if (tail != null) tail.cancel();
            releasePages();
            tail = null;
            page = null;
        }
    }
}
