package net.methanium.veiled.game.knowledge.information.domain;

import java.util.Iterator;
import java.util.List;
import java.util.function.Function;
import net.methanium.veiled.game.knowledge.information.delivery.ReceivedInformationValue;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.value.InformationValueType;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;

record CopiedPacketInputs(InformationCandidateSet original, ReceivedInformationValue template)
        implements DomainInputs.Streaming {
    ExactWork<InformationCandidateSet> beginCandidateSet() {
        return original.beginCombinationPacket(template);
    }

    @Override
    public ExactWork<Void> beginVisit(Function<InformationValue, ExactWork<Void>> visitor) {
        return beginVisit(null, visitor);
    }

    @Override
    public ExactWork<Void> beginVisit(InformationCandidateStore store, Function<InformationValue, ExactWork<Void>> visitor) {
        return new ExactWork.Cancellable<>("Cancelled candidate copy") {
            private final InformationCandidateSet.Packet projection = original.packet(template);
            private InformationCandidateStore.UniqueValues seen;
            private InformationCandidateSet.Lease lease;
            private InformationCandidateSet.Cursor cursor = original.firstPage();
            private Iterator<InformationValue> values = List.<InformationValue>of().iterator();
            private ExactWork<InformationCandidateSet.Page> read;
            private ExactWork<List<InformationValue>> filter;
            private ExactWork<Void> visit;
            private boolean truthDone;

            @Override
            protected boolean advanceActive(ResolutionWorkBudget budget) {
                while (true) {
                    if (visit != null && !visit.advance(budget)) return false;
                    visit = null;
                    if (values.hasNext()) {
                        if (!budget.trySpend()) return false;
                        visit = visitor.apply(projection.present(values.next()));
                    } else if (filter != null) {
                        if (!filter.advance(budget)) return false;
                        values = filter.completedValue().iterator();
                        filter = null;
                    } else if (cursor != null) {
                        if (lease == null) lease = original.retain();
                        if (read == null) read = lease.beginRead(cursor);
                        if (!read.advance(budget)) return false;
                        var page = read.completedValue();
                        cursor = page.next();
                        filter = unique().beginFilter(page.values().stream()
                            .filter(value -> value.type() != InformationValueType.RECEIVED_INFORMATION).toList());
                        read = null;
                    } else if (!truthDone) {
                        if (!budget.trySpend()) return false;
                        truthDone = true;
                        filter = unique().beginFilter(List.of(template.deliveredValue()));
                    } else {
                        release();
                        return true;
                    }
                }
            }

            @Override
            public Void completedValue() {
                if (!truthDone || isCancelled() || visit != null || filter != null || values.hasNext()) {
                    throw new IllegalStateException("Candidate copy is incomplete");
                }
                return null;
            }

            private InformationCandidateStore.UniqueValues unique() {
                if (seen == null) {
                    seen = store == null || original.candidateCount().compareTo(
                        java.math.BigInteger.valueOf(InformationCandidateSet.PAGE_SIZE)) <= 0
                        ? InformationCandidateStore.residentUniqueValues() : store.openUniqueValues();
                }
                return seen;
            }

            private void release() {
                if (lease != null) lease.close();
                if (seen != null) seen.close();
                lease = null;
                seen = null;
            }

            @Override
            protected void cancelPending() {
                if (read != null) read.cancel();
                if (filter != null) filter.cancel();
                if (visit != null) visit.cancel();
                release();
            }
        };
    }
}
