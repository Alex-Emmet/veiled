package net.methanium.veiled.game.knowledge.information.domain;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigInteger;
import java.util.UUID;
import java.util.stream.IntStream;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.knowledge.information.delivery.ReceivedInformationValue;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import org.junit.jupiter.api.Test;

class PlayerListCandidateStoreTest {
    @Test
    void indexedReadPreservesEnumerationOrderAfterEviction() {
        var players = IntStream.range(0, 12).mapToObj(index -> new UUID(0, index)).toList();
        var truth = InformationValue.players(players.subList(0, 5).reversed());
        var inputs = new PlayerListInputs(players, 5, truth);
        var expected = inputs.enumerate();
        var set = inputs.beginCandidateSet().finish();
        assertEquals(BigInteger.valueOf(expected.size()), set.candidateCount());

        var cursor = set.firstPage();
        try (var lease = set.retain()) {
            var first = lease.beginRead(cursor).finish();
            int offset = 0;
            while (cursor != null) {
                var read = lease.beginRead(cursor);
                assertFalse(read.advance(new ResolutionWorkBudget(0)));
                while (!read.advance(new ResolutionWorkBudget(13))) {}
                var page = read.completedValue();
                assertEquals(expected.subList(offset, offset + page.values().size()), page.values());
                offset += page.values().size();
                cursor = page.next();
            }

            var restored = lease.beginRead(set.firstPage()).finish();
            assertNotSame(first, restored);
            assertEquals(first, restored);
            assertSame(truth, restored.values().getFirst());
            assertEquals(expected.getLast(), lease.beginReadOrdinal(set.candidateCount().subtract(BigInteger.ONE)).finish());
        }
    }

    @Test
    void ordinalReadCanReachTheEndOfADomainLargerThanLong() {
        var players = IntStream.range(0, 70).mapToObj(index -> new UUID(0, index)).toList();
        var truth = InformationValue.players(players.subList(0, 35));
        var set = new PlayerListInputs(players, 35, truth).beginCandidateSet().finish();
        assertEquals(new BigInteger("112186277816662845432"), set.candidateCount());

        var lastOrdinal = set.candidateCount().subtract(BigInteger.ONE);
        var lease = set.retain();
        var read = lease.beginReadOrdinal(lastOrdinal);
        assertFalse(read.advance(new ResolutionWorkBudget(1)));
        assertEquals(InformationValue.players(players.subList(35, 70)), read.finish());
        lease.close();
        assertThrows(IllegalStateException.class, () -> lease.beginReadOrdinal(lastOrdinal));
    }

    @Test
    void combinationPacketKeepsLargeOrdinalsAndOnlyAppendsAnAbsentDeliveredValue() {
        var players = IntStream.range(0, 70).mapToObj(index -> new UUID(0, index)).toList();
        var mechanicallyOrdered = InformationValue.players(players.subList(0, 35).reversed());
        var source = new PlayerListInputs(players, 35, mechanicallyOrdered).beginCandidateSet().finish();
        var originalRecipient = players.getFirst();
        var template = new ReceivedInformationValue(originalRecipient, ObservationType.CUSTOM,
            InformationSubject.none(), mechanicallyOrdered, "reading");
        var copied = source.beginCombinationPacket(template).finish();
        assertEquals(source.candidateCount(), copied.candidateCount());
        assertEquals(InformationValue.receivedInformation(template), copied.beginReadOrdinal(BigInteger.ZERO).finish());

        var omittedOrder = InformationValue.players(players.subList(0, 35));
        var missing = new ReceivedInformationValue(originalRecipient, template.originalType(),
            template.originalSubject(), omittedOrder, template.sourceId());
        var withTail = source.beginCombinationPacket(missing).finish();
        assertEquals(source.candidateCount().add(BigInteger.ONE), withTail.candidateCount());
        assertEquals(InformationValue.receivedInformation(missing), withTail.beginReadOrdinal(source.candidateCount()).finish());
        assertEquals(InformationValue.players(players.subList(35, 70)), withTail
            .beginReadOrdinal(source.candidateCount().subtract(BigInteger.ONE)).finish().receivedInformation().deliveredValue());
    }
}
