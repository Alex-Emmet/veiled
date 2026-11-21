package net.methanium.veiled.client.history;

import static net.methanium.veiled.network.history.HistoryHead.Kind.KNOWLEDGE;
import static net.methanium.veiled.network.history.HistoryHead.Kind.PUBLIC_ACTIONS;
import static net.methanium.veiled.network.history.HistoryHead.Kind.PUBLIC_DECLARATIONS;
import static org.junit.jupiter.api.Assertions.*;

import com.google.common.hash.Hashing;
import io.netty.buffer.Unpooled;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.methanium.veiled.client.history.ClientMatchHistory.Status;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.presentation.PublicDeclaration;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.codec.gameplay.KnowledgeViewCodec;
import net.methanium.veiled.network.codec.gameplay.PlayerGameViewCodec;
import net.methanium.veiled.network.history.HistoryHead;
import net.methanium.veiled.network.history.HistoryHead.Kind;
import net.methanium.veiled.network.history.HistoryPagePayload;
import net.methanium.veiled.network.history.HistoryRequestPayload;
import net.methanium.veiled.network.history.HistoryTransportLimits;
import net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;
import net.methanium.veiled.network.view.gameplay.publicview.PublicActionKind;
import net.methanium.veiled.network.view.gameplay.publicview.PublicActionView;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

class HistoryTransferStateTest {
    private static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration BUSY_DELAY = Duration.ofMillis(250);
    private static final byte[] EMPTY_PAGE = new byte[Integer.BYTES];

    private final AtomicLong now = new AtomicLong();
    private final List<HistoryRequestPayload> sends = new ArrayList<>();
    private final List<Map<Kind, List<?>>> installations = new ArrayList<>();
    private final UUID match = UUID.randomUUID();
    private final HistoryHead knowledge = head(KNOWLEDGE);
    private final HistoryHead actions = head(PUBLIC_ACTIONS);
    private final HistoryHead declarations = head(PUBLIC_DECLARATIONS);
    private final HistoryTransferState state = new HistoryTransferState(now::get, sends::add, installations::add);

    @Test
    void busyExhaustionRecoversTheUnchangedObserverHead() {
        var first = observerActions();

        for (int attempt = 0; attempt < 8; attempt++) {
            assertSame(first, last(PUBLIC_ACTIONS));
            var previousSends = sends.size();
            reject(first, HistoryPagePayload.Status.BUSY);
            state.announce(match, true, actions, declarations);
            advance(BUSY_DELAY);
            assertEquals(previousSends + (attempt == 7 ? 0 : 1), sends.size());
        }

        assertEquals(Status.LOADING, state.status(match));
        assertTrue(installations.isEmpty());
        advance(RESPONSE_TIMEOUT.minusMillis(1));
        state.announce(match, true, actions, declarations);
        assertSame(first, last(PUBLIC_ACTIONS));
        advance(Duration.ofMillis(1));

        var restarted = last(PUBLIC_ACTIONS);
        assertEquals(actions, restarted.head());
        assertTrue(restarted.requestId() > first.requestId());
        complete(first, EMPTY_PAGE);
        assertEquals(Status.LOADING, state.status(match));

        var action = action(1);
        complete(restarted, actions(action));
        assertEquals(Status.CURRENT, state.status(match));
        assertEquals(List.of(action), state.visible(PUBLIC_ACTIONS));
    }

    @Test
    void afterTimeoutRecoveryRequestsTheLatestDesiredHead() {
        var first = observerActions();

        var newer = next(actions);
        state.announce(match, true, newer, declarations);
        assertSame(first, last(PUBLIC_ACTIONS));
        exhaust(first);
        advance(RESPONSE_TIMEOUT);

        var restarted = last(PUBLIC_ACTIONS);
        assertEquals(newer, restarted.head());
        assertNull(restarted.cursor());
        complete(restarted, EMPTY_PAGE);
        assertEquals(Status.CURRENT, state.status(match));
    }

    @Test
    void expiredContinuationRestartsInFullWithoutDuplicateActions() {
        var first = action(1);
        var continuation = complete(observerActions(), actions(first));
        var second = action(2);

        state.announce(match, true, next(actions), declarations);
        var delta = last(PUBLIC_ACTIONS);
        assertEquals(continuation, delta.continuation());
        exhaust(delta);
        advance(RESPONSE_TIMEOUT);
        var retriedDelta = last(PUBLIC_ACTIONS);
        assertEquals(continuation, retriedDelta.continuation());
        reject(retriedDelta, HistoryPagePayload.Status.RESET_REQUIRED);

        var full = last(PUBLIC_ACTIONS);
        assertTrue(full.requestId() > retriedDelta.requestId());
        assertEquals(delta.head(), full.head());
        assertNull(full.continuation());
        assertNull(full.cursor());
        assertEquals(List.of(first), state.visible(PUBLIC_ACTIONS));

        complete(full, actions(first, second));
        assertEquals(List.of(first, second), state.visible(PUBLIC_ACTIONS));
        assertEquals(Status.CURRENT, state.status(match));
    }

    @Test
    void freshResetsCoolDownAndCursorResetsRestartImmediately() {
        var first = observerActions();
        var cursor = UUID.randomUUID();
        var stagedAction = action(1);
        receive(first, HistoryPagePayload.Status.MORE, cursor, null, actions(stagedAction));
        var more = last(PUBLIC_ACTIONS);
        assertEquals(cursor, more.cursor());

        reject(more, HistoryPagePayload.Status.RESET_REQUIRED);
        var full = last(PUBLIC_ACTIONS);
        assertNotEquals(more.requestId(), full.requestId());
        assertNull(full.cursor());

        for (int cycle = 0; cycle < 2; cycle++) {
            var rejected = last(PUBLIC_ACTIONS);
            reject(rejected, HistoryPagePayload.Status.RESET_REQUIRED);
            assertSame(rejected, last(PUBLIC_ACTIONS));
            advance(RESPONSE_TIMEOUT);
            assertTrue(last(PUBLIC_ACTIONS).requestId() > rejected.requestId());
        }

        complete(last(PUBLIC_ACTIONS), actions(stagedAction));
        assertEquals(List.of(stagedAction), state.visible(PUBLIC_ACTIONS));
    }

    @Test
    void aRestartCannotCombineBytesWithAnAbandonedFragment() {
        var declaration = new PublicDeclaration(1, 1, "a".repeat(24_000), "b".repeat(24_000), "c".repeat(24_000));
        var row = encode(body -> PlayerGameViewCodec.publicDeclaration(body, declaration));
        var digest = Hashing.sha256().hashBytes(row).asBytes();
        var id = UUID.randomUUID();

        fragment(observerDeclarations(), id, row, digest, 0);
        exhaust(last(PUBLIC_DECLARATIONS));
        advance(RESPONSE_TIMEOUT);

        var restarted = last(PUBLIC_DECLARATIONS);
        assertNull(restarted.cursor());
        fragment(restarted, id, row, digest, HistoryTransportLimits.FRAGMENT_BYTES);
        assertEquals(Status.UNAVAILABLE, state.status(match));
        assertTrue(state.visible(PUBLIC_DECLARATIONS).isEmpty());

        state.announce(match, true, actions, next(declarations));
        fragment(last(PUBLIC_DECLARATIONS), id, row, digest, 0);
        fragment(last(PUBLIC_DECLARATIONS), id, row, digest, HistoryTransportLimits.FRAGMENT_BYTES);
        complete(last(PUBLIC_DECLARATIONS), EMPTY_PAGE);
        assertEquals(List.of(declaration), state.visible(PUBLIC_DECLARATIONS));
        assertEquals(Status.CURRENT, state.status(match));
    }

    @Test
    void aBadFragmentChecksumPreventsInstallation() {
        var declaration = new PublicDeclaration(1, 1, "a".repeat(24_000), "b".repeat(24_000), "c".repeat(24_000));
        var row = encode(body -> PlayerGameViewCodec.publicDeclaration(body, declaration));
        var id = UUID.randomUUID();
        var digest = new byte[32];

        fragment(observerDeclarations(), id, row, digest, 0);
        fragment(last(PUBLIC_DECLARATIONS), id, row, digest, HistoryTransportLimits.FRAGMENT_BYTES);

        assertEquals(Status.UNAVAILABLE, state.status(match));
        assertTrue(installations.isEmpty());
    }

    @Test
    void allVisibleStreamsAdvanceTogetherAfterDeclarationsRecover() {
        var firstLetter = letter(1);
        var secondLetter = letter(2);
        var firstAction = action(1);
        var secondAction = action(2);
        var firstDeclaration = new PublicDeclaration(1, 1, "first", "", "");
        var secondDeclaration = new PublicDeclaration(2, 1, "second", "", "");

        state.announce(match, false, knowledge, actions, declarations);
        complete(last(KNOWLEDGE), knowledge(firstLetter));
        complete(last(PUBLIC_ACTIONS), actions(firstAction));
        complete(last(PUBLIC_DECLARATIONS), declarations(firstDeclaration));

        state.announce(match, false, next(knowledge), next(actions), next(declarations));
        complete(last(KNOWLEDGE), knowledge(secondLetter));
        complete(last(PUBLIC_ACTIONS), actions(secondAction));
        var pending = last(PUBLIC_DECLARATIONS);
        exhaust(pending);

        assertEquals(1, installations.size());
        assertEquals(Status.LOADING, state.status(match));
        assertEquals(List.of(firstLetter), state.visible(KNOWLEDGE));
        assertEquals(List.of(firstAction), state.visible(PUBLIC_ACTIONS));
        assertEquals(List.of(firstDeclaration), state.visible(PUBLIC_DECLARATIONS));

        advance(RESPONSE_TIMEOUT);
        assertEquals(pending.continuation(), last(PUBLIC_DECLARATIONS).continuation());
        complete(last(PUBLIC_DECLARATIONS), declarations(secondDeclaration));
        assertEquals(2, installations.size());
        assertEquals(Status.CURRENT, state.status(match));
        assertEquals(List.of(firstLetter, secondLetter), state.visible(KNOWLEDGE));
        assertEquals(List.of(firstAction, secondAction), state.visible(PUBLIC_ACTIONS));
        assertEquals(List.of(firstDeclaration, secondDeclaration), state.visible(PUBLIC_DECLARATIONS));
    }

    @Test
    void anOversizedEntryStaysTerminalUntilItsHeadChanges() {
        var first = action(1);
        complete(observerDeclarations(first), EMPTY_PAGE);

        var oversized = next(actions);
        state.announce(match, true, oversized, declarations);
        var pending = last(PUBLIC_ACTIONS);
        reject(pending, HistoryPagePayload.Status.ENTRY_TOO_LARGE);
        state.announce(match, true, oversized, declarations);
        advance(RESPONSE_TIMEOUT.multipliedBy(10));

        assertSame(pending, last(PUBLIC_ACTIONS));
        assertEquals(Status.UNAVAILABLE, state.status(match));
        assertEquals(List.of(first), state.visible(PUBLIC_ACTIONS));

        state.announce(match, true, next(oversized), declarations);
        assertNotEquals(pending.requestId(), last(PUBLIC_ACTIONS).requestId());
        var second = action(2);
        complete(last(PUBLIC_ACTIONS), actions(second));
        assertEquals(Status.CURRENT, state.status(match));
        assertEquals(List.of(first, second), state.visible(PUBLIC_ACTIONS));
    }

    @Test
    void invalidRowsAndTrailingDataLeaveThePreviousViewIntact() {
        var first = action(1);
        complete(observerDeclarations(first), EMPTY_PAGE);

        var malformed = next(actions);
        state.announce(match, true, malformed, declarations);
        var invalidRow = ByteBuffer.allocate(Integer.BYTES + 1).putInt(1).put((byte) 0xff).array();
        complete(last(PUBLIC_ACTIONS), invalidRow);
        assertEquals(Status.UNAVAILABLE, state.status(match));

        state.announce(match, true, next(malformed), declarations);
        var trailing = encode(body -> {
            body.writeInt(1);
            PlayerGameViewCodec.publicAction(body, action(2));
            body.writeByte(0);
        });
        complete(last(PUBLIC_ACTIONS), trailing);
        assertEquals(Status.UNAVAILABLE, state.status(match));
        assertEquals(1, installations.size());
        assertEquals(List.of(first), state.visible(PUBLIC_ACTIONS));
    }

    @Test
    void replacingAStreamIdInvalidatesItsContinuationAndPendingRequest() {
        complete(observerDeclarations(action(1)), EMPTY_PAGE);

        state.announce(match, true, next(actions), declarations);
        var old = last(PUBLIC_ACTIONS);
        assertNotNull(old.continuation());

        state.announce(match, true, head(PUBLIC_ACTIONS), declarations);
        var replacement = last(PUBLIC_ACTIONS);
        assertNull(replacement.continuation());
        complete(old, actions(action(2)));
        assertEquals(1, installations.size());
        assertEquals(List.of(action(1)), state.visible(PUBLIC_ACTIONS));

        complete(replacement, actions(action(3)));
        assertEquals(List.of(action(3)), state.visible(PUBLIC_ACTIONS));
    }

    @Test
    void closingAndReconnectingRejectsResponsesFromThePreviousConnection() {
        var old = observerActions();
        exhaust(old);
        state.clear();
        assertNoSendsAfterTimeout();

        state.announce(match, true, actions, declarations);
        var reconnected = last(PUBLIC_ACTIONS);
        assertTrue(reconnected.requestId() > old.requestId());
        complete(old, actions(action(1)));
        complete(last(PUBLIC_DECLARATIONS), EMPTY_PAGE);
        assertEquals(Status.LOADING, state.status(match));

        complete(reconnected, EMPTY_PAGE);
        assertEquals(Status.CURRENT, state.status(match));
        assertTrue(state.visible(PUBLIC_ACTIONS).isEmpty());
    }

    @Test
    void closingAMatchCancelsPendingRequestsAndClearsInstalledRows() {
        complete(observerDeclarations(action(1)), EMPTY_PAGE);
        state.announce(match, true, actions, next(declarations));
        var pending = last(PUBLIC_DECLARATIONS);

        state.clear();
        complete(pending, declarations(new PublicDeclaration(1, 1, "old", "", "")));
        assertNoSendsAfterTimeout();
        assertEquals(1, installations.size());
        assertTrue(state.visible(PUBLIC_ACTIONS).isEmpty());
        assertTrue(state.visible(PUBLIC_DECLARATIONS).isEmpty());
    }

    @Test
    void switchingToObserverDiscardsPrivateHistoryAndPendingParticipantRequests() {
        state.announce(match, false, knowledge, actions, declarations);
        complete(last(KNOWLEDGE), knowledge(letter(1)));
        complete(last(PUBLIC_ACTIONS), actions(action(1)));
        complete(last(PUBLIC_DECLARATIONS), EMPTY_PAGE);

        state.announce(match, false, next(knowledge), next(actions), declarations);
        var privateRequest = last(KNOWLEDGE);
        var participantRequest = last(PUBLIC_ACTIONS);

        state.announce(match, true, knowledge, actions, declarations);
        assertTrue(state.visible(KNOWLEDGE).isEmpty());
        assertTrue(state.visible(PUBLIC_ACTIONS).isEmpty());
        assertSame(privateRequest, last(KNOWLEDGE));
        var observerRequest = last(PUBLIC_ACTIONS);

        complete(privateRequest, knowledge(letter(2)));
        complete(participantRequest, actions(action(2)));
        advance(RESPONSE_TIMEOUT);
        assertSame(privateRequest, last(KNOWLEDGE));
        assertSame(observerRequest, last(PUBLIC_ACTIONS));
        assertEquals(1, installations.size());

        complete(last(PUBLIC_DECLARATIONS), EMPTY_PAGE);
        complete(observerRequest, actions(action(3)));
        assertEquals(Status.CURRENT, state.status(match));
        assertTrue(state.visible(KNOWLEDGE).isEmpty());
        assertEquals(List.of(action(3)), state.visible(PUBLIC_ACTIONS));
    }

    @Test
    void reconnectPublishesInitialLettersOnceAndLaterLettersAsLiveHistory() {
        var initialLetter = letter(1);
        var previousSession = participantDeclarations(initialLetter);
        complete(previousSession, EMPTY_PAGE);

        state.clear();
        exhaust(participantDeclarations(initialLetter));
        complete(previousSession, EMPTY_PAGE);
        assertEquals(1, installations.size());

        advance(RESPONSE_TIMEOUT);
        var recovered = last(PUBLIC_DECLARATIONS);
        var continuation = complete(recovered, EMPTY_PAGE);
        receive(recovered, HistoryPagePayload.Status.COMPLETE, null, continuation, EMPTY_PAGE);
        assertEquals(2, installations.size());
        assertEquals(List.of(initialLetter), installations.getLast().get(KNOWLEDGE));

        state.announce(match, false, next(knowledge), actions, declarations);
        var newLetter = letter(2);
        complete(last(KNOWLEDGE), knowledge(newLetter));
        assertEquals(List.of(initialLetter, newLetter), state.visible(KNOWLEDGE));
        assertEquals(3, installations.size());
        assertTrue(installations.getLast().isEmpty());
    }

    @Test
    void aSendExceptionStartsACooldownAndKeepsTheDesiredHead() {
        var attempted = new ArrayList<HistoryRequestPayload>();
        var transfer = new HistoryTransferState(now::get, request -> {
            attempted.add(request);
            if (attempted.size() == 1) throw new IllegalStateException("Connection cannot send");
        }, installations::add);
        transfer.announce(match, true, actions);
        transfer.announce(match, true, actions);
        assertEquals(1, attempted.size());

        now.addAndGet(RESPONSE_TIMEOUT.toNanos());
        transfer.poll();
        assertEquals(2, attempted.size());
        assertEquals(actions, attempted.getLast().head());
        assertTrue(attempted.getLast().requestId() > attempted.getFirst().requestId());
    }

    private static HistoryHead head(Kind kind) {
        return new HistoryHead(UUID.randomUUID(), kind, 1);
    }

    private static HistoryHead next(HistoryHead head) {
        return new HistoryHead(head.streamId(), head.kind(), head.revision() + 1);
    }

    private HistoryRequestPayload observerActions() {
        state.announce(match, true, actions, declarations);
        complete(last(PUBLIC_DECLARATIONS), EMPTY_PAGE);
        return last(PUBLIC_ACTIONS);
    }

    private HistoryRequestPayload observerDeclarations(PublicActionView... initialActions) {
        state.announce(match, true, actions, declarations);
        complete(last(PUBLIC_ACTIONS), actions(initialActions));
        return last(PUBLIC_DECLARATIONS);
    }

    private HistoryRequestPayload participantDeclarations(KnowledgeView initialLetter) {
        state.announce(match, false, knowledge, actions, declarations);
        complete(last(KNOWLEDGE), knowledge(initialLetter));
        complete(last(PUBLIC_ACTIONS), EMPTY_PAGE);
        return last(PUBLIC_DECLARATIONS);
    }

    private HistoryRequestPayload last(Kind kind) {
        return sends.reversed().stream().filter(request -> request.head().kind() == kind).findFirst().orElseThrow();
    }

    private void advance(Duration time) {
        now.addAndGet(time.toNanos());
        state.poll();
    }

    private void exhaust(HistoryRequestPayload request) {
        for (int attempt = 1; attempt < 8; attempt++) {
            int sent = sends.size();
            advance(RESPONSE_TIMEOUT);
            assertSame(request, last(request.head().kind()));
            assertEquals(sent + 1, sends.size());
        }
        assertNoSendsAfterTimeout();
    }

    private void assertNoSendsAfterTimeout() {
        int sent = sends.size();
        advance(RESPONSE_TIMEOUT);
        assertEquals(sent, sends.size());
    }

    private UUID complete(HistoryRequestPayload request, byte[] body) {
        var continuation = UUID.randomUUID();
        receive(request, HistoryPagePayload.Status.COMPLETE, null, continuation, body);
        return continuation;
    }

    private void reject(HistoryRequestPayload request, HistoryPagePayload.Status status) {
        receive(request, status, null, null, new byte[0]);
    }

    private void fragment(HistoryRequestPayload request, UUID id, byte[] row, byte[] digest, int offset) {
        int length = Math.min(HistoryTransportLimits.FRAGMENT_BYTES, row.length - offset);
        var body = ByteBuffer.allocate(HistoryTransportLimits.FRAGMENT_HEADER_BYTES + length);
        body.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
        body.putInt(row.length).putInt(offset).put(digest).put(row, offset, length);
        receive(request, HistoryPagePayload.Status.FRAGMENT, UUID.randomUUID(), null, body.array());
    }

    private void receive(HistoryRequestPayload request, HistoryPagePayload.Status status,
            UUID cursor, UUID continuation, byte[] body) {
        state.receive(new HistoryPagePayload(request.matchId(), request.head(), request.requestId(),
            cursor, status, continuation, body), RegistryAccess.EMPTY);
    }

    private PublicActionView action(int sequence) {
        return new PublicActionView(1, sequence, match, "action", PublicActionKind.PLAYER_ACTION, AbilityTargetData.none());
    }

    private static KnowledgeView letter(int value) {
        return new KnowledgeView(ObservationType.COUNT_RESULT, InformationSubject.none(),
            InformationValue.integer(value), "history", value, MatchPhase.NIGHT_RESOLUTION);
    }

    private static byte[] knowledge(KnowledgeView letter) {
        return encode(body -> {
            body.writeInt(1);
            body.writeBoolean(false);
            body.writeBoolean(true);
            body.writeUUID(UUID.randomUUID());
            KnowledgeViewCodec.CODEC.encode(body, letter);
        });
    }

    private static byte[] actions(PublicActionView... actions) {
        return encode(body -> {
            body.writeInt(actions.length);
            for (var action : actions) PlayerGameViewCodec.publicAction(body, action);
        });
    }

    private static byte[] declarations(PublicDeclaration declaration) {
        return encode(body -> {
            body.writeInt(1);
            PlayerGameViewCodec.publicDeclaration(body, declaration);
        });
    }

    private static byte[] encode(Consumer<RegistryFriendlyByteBuf> writer) {
        var body = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            writer.accept(body);
            var bytes = new byte[body.readableBytes()];
            body.readBytes(bytes);
            return bytes;
        } finally {
            body.release();
        }
    }
}
