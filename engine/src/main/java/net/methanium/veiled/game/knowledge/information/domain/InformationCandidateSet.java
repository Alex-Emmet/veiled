package net.methanium.veiled.game.knowledge.information.domain;

import java.math.BigInteger;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.knowledge.information.delivery.ReceivedInformationValue;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.mechanics.resolution.SegmentedList;

public final class InformationCandidateSet {
    public static final int PAGE_SIZE = 128;
    private static final int MAX_CACHED_PAGES = 4;
    private static final AtomicLong IDENTITIES = new AtomicLong();
    private final long identity = IDENTITIES.updateAndGet(Math::incrementExact);
    private final Source source;
    private final InformationCandidateSet packetInner;
    private final LinkedHashMap<BigInteger, Page> pages = new LinkedHashMap<>(MAX_CACHED_PAGES, .75f, true);

    public sealed interface Source permits Resident, Paged, Packet, PlayerListInputs.Combinations {
        BigInteger count();
        ExactWork<InformationValue> beginRead(BigInteger ordinal);
    }

    private record Resident(List<InformationValue> values) implements Source {
        private Resident {
            values = Collections.unmodifiableList(values);
        }

        @Override
        public BigInteger count() {
            return BigInteger.valueOf(values.size());
        }

        @Override
        public ExactWork<InformationValue> beginRead(BigInteger ordinal) {
            return ExactWork.once(() -> values.get(ordinal.intValueExact()));
        }
    }

    private record Paged(int size, InformationCandidateStore.Reader reader) implements Source {
        @Override
        public BigInteger count() {
            return BigInteger.valueOf(size);
        }

        @Override
        public ExactWork<InformationValue> beginRead(BigInteger ordinal) {
            int index = ordinal.intValueExact();
            return reader.beginRead(index / PAGE_SIZE).map(values -> values.get(index % PAGE_SIZE));
        }
    }

    record Packet(Source inner, UUID recipient, ObservationType originalType,
            InformationSubject originalSubject, String sourceId, InformationValue tail) implements Source {
        @Override
        public BigInteger count() {
            return tail == null ? inner.count() : inner.count().add(BigInteger.ONE);
        }

        @Override
        public ExactWork<InformationValue> beginRead(BigInteger ordinal) {
            return isTail(ordinal) ? ExactWork.once(() -> tail) : inner.beginRead(ordinal).map(this::present);
        }

        boolean isTail(BigInteger ordinal) {
            return tail != null && ordinal.equals(inner.count());
        }

        InformationValue present(InformationValue value) {
            return InformationValue.receivedInformation(new ReceivedInformationValue(recipient,
                originalType, originalSubject, value, sourceId));
        }
    }

    public record Cursor(long set, BigInteger nextOrdinal) {
        public Cursor {
            Objects.requireNonNull(nextOrdinal);
        }
    }

    public record Page(List<InformationValue> values, Cursor next) {
        public Page {
            values = List.copyOf(values);
        }
    }

    public static final class Lease implements AutoCloseable {
        private InformationCandidateSet set;

        private Lease(InformationCandidateSet set) {
            this.set = set;
        }

        public ExactWork<Page> beginRead(Cursor cursor) {
            return requireOpen().beginRead(cursor);
        }

        public ExactWork<InformationValue> beginReadOrdinal(BigInteger ordinal) {
            return requireOpen().beginReadOrdinal(ordinal);
        }

        private InformationCandidateSet requireOpen() {
            if (set == null) throw new IllegalStateException("Candidate lease is closed");
            return set;
        }

        @Override
        public void close() {
            set = null;
        }
    }

    public InformationCandidateSet(List<InformationValue> values) {
        this(new Resident(SegmentedList.freeze(values)));
    }

    public InformationCandidateSet(Source source) {
        this.source = Objects.requireNonNull(source);
        this.packetInner = source instanceof Packet packet ? new InformationCandidateSet(packet.inner()) : null;
    }

    public Source archiveSource() {
        return switch (source) {
            case Paged ignored -> new Resident(asList());
            case Packet packet -> new Packet(packetInner.archiveSource(), packet.recipient(),
                packet.originalType(), packet.originalSubject(), packet.sourceId(), packet.tail());
            default -> source;
        };
    }

    static InformationCandidateSet paged(int size, InformationCandidateStore.Reader reader) {
        return new InformationCandidateSet(new Paged(size, reader));
    }

    Packet packet(ReceivedInformationValue template) {
        return packet(template, null);
    }

    private Packet packet(ReceivedInformationValue template, InformationValue tail) {
        return new Packet(source, template.recipient(), template.originalType(), template.originalSubject(), template.sourceId(), tail);
    }

    ExactWork<InformationCandidateSet> beginCombinationPacket(ReceivedInformationValue template) {
        if (!(source instanceof PlayerListInputs.Combinations combinations)) return null;
        return combinations.beginContains(template.deliveredValue()).map(found -> new InformationCandidateSet(
            packet(template, found ? null : InformationValue.receivedInformation(template))));
    }

    public BigInteger candidateCount() {
        return source.count();
    }

    public Lease retain() {
        return new Lease(this);
    }

    public boolean requiresResumableRead() {
        return requiresResumableRead(source);
    }

    private static boolean requiresResumableRead(Source source) {
        return switch (source) {
            case Resident ignored -> false;
            case Packet packet -> requiresResumableRead(packet.inner());
            default -> true;
        };
    }

    public Cursor firstPage() {
        return new Cursor(identity, BigInteger.ZERO);
    }

    public ExactWork<Page> beginRead(Cursor cursor) {
        if (identity != cursor.set()) throw new IllegalArgumentException("Cursor belongs to a different information candidate set");
        BigInteger start = cursor.nextOrdinal();
        BigInteger count = candidateCount();
        checkOrdinal(start, count);
        int size = count.subtract(start).min(BigInteger.valueOf(PAGE_SIZE)).intValueExact();
        BigInteger end = start.add(BigInteger.valueOf(size));
        Cursor next = end.equals(count) ? null : new Cursor(identity, end);
        if (size == 0) return ExactWork.once(() -> new Page(List.of(), null));
        if (source instanceof Resident resident) return ExactWork.once(() ->
            new Page(resident.values().subList(start.intValueExact(), end.intValueExact()), next));

        return new ExactWork.Capture<>("Candidate page read was cancelled", "Candidate page is incomplete") {
            private List<InformationValue> values;
            private ExactWork<InformationValue> pending;
            private ExactWork<List<InformationValue>> pageRead;

            @Override
            protected Page capture(ResolutionWorkBudget budget) {
                if (values == null && pageRead == null) {
                    if (!budget.trySpend()) return null;
                    Page cached;
                    synchronized (pages) {
                        cached = pages.get(start);
                    }
                    if (cached != null) return cached;
                    if (source instanceof Paged paged && start.intValueExact() % PAGE_SIZE == 0) {
                        pageRead = paged.reader().beginRead(start.intValueExact() / PAGE_SIZE);
                    } else {
                        values = new ArrayList<>(size);
                    }
                }
                if (pageRead != null) {
                    if (!pageRead.advance(budget)) return null;
                    values = pageRead.completedValue();
                    if (values.size() != size) throw new IllegalStateException("Incorrect candidate page size");
                } else {
                    while (values.size() < size) {
                        if (pending == null) pending = beginReadOrdinal(start.add(BigInteger.valueOf(values.size())));
                        if (!pending.advance(budget)) return null;
                        values.add(pending.completedValue());
                        pending = null;
                    }
                }
                var result = new Page(values, next);
                values = null;
                synchronized (pages) {
                    pages.put(start, result);
                    if (pages.size() > MAX_CACHED_PAGES) pages.pollFirstEntry();
                }
                return result;
            }

            @Override
            protected void cancelPending() {
                if (pending != null) pending.cancel();
                if (pageRead != null) pageRead.cancel();
                pending = null;
                pageRead = null;
                values = null;
                forgetResult();
            }
        };
    }

    public ExactWork<InformationValue> beginReadOrdinal(BigInteger ordinal) {
        checkOrdinal(ordinal, candidateCount().subtract(BigInteger.ONE));
        if (source instanceof Paged) {
            int index = ordinal.intValueExact();
            return beginRead(new Cursor(identity, BigInteger.valueOf(index - index % PAGE_SIZE)))
                .map(page -> page.values().get(index % PAGE_SIZE));
        }
        if (source instanceof Packet packet && !packet.isTail(ordinal)) {
            return packetInner.beginReadOrdinal(ordinal).map(packet::present);
        }
        return source.beginRead(ordinal);
    }

    private static void checkOrdinal(BigInteger ordinal, BigInteger maximum) {
        if (ordinal.signum() < 0 || ordinal.compareTo(maximum) > 0) {
            throw new IndexOutOfBoundsException("Candidate ordinal " + ordinal);
        }
    }

    public List<InformationValue> asList() {
        if (source instanceof Resident resident) return resident.values();
        if (candidateCount().bitLength() > 31) throw new IllegalStateException("Candidate domain exceeds the list index range");
        int size = candidateCount().intValueExact();
        return new AbstractList<>() {
            @Override
            public InformationValue get(int index) {
                return beginReadOrdinal(BigInteger.valueOf(index)).finishBlocking();
            }

            @Override
            public int size() {
                return size;
            }
        };
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof InformationCandidateSet set)) return false;
        if (source.equals(set.source)) return true;
        return candidateCount().equals(set.candidateCount()) && candidateCount().bitLength() <= 31
            && asList().equals(set.asList());
    }

    @Override
    public int hashCode() {
        return candidateCount().hashCode();
    }
}
