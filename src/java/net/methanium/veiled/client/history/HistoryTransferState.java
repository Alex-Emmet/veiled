package net.methanium.veiled.client.history;

import io.netty.buffer.Unpooled;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.history.ClientMatchHistory.Status;
import net.methanium.veiled.network.codec.gameplay.KnowledgeViewCodec;
import net.methanium.veiled.network.codec.gameplay.PlayerGameViewCodec;
import net.methanium.veiled.network.history.HistoryHead;
import net.methanium.veiled.network.history.HistoryHead.Kind;
import net.methanium.veiled.network.history.HistoryPagePayload;
import net.methanium.veiled.network.history.HistoryRequestPayload;
import net.methanium.veiled.network.history.HistoryRows;
import net.methanium.veiled.network.history.HistoryTransportLimits;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;

final class HistoryTransferState {
    private static final int MAX_ATTEMPTS_PER_PAGE = 8;
    private static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration BUSY_DELAY = Duration.ofMillis(250);

    private static final class FragmentStage {
        private final UUID id;
        private final byte[] encoded;
        private final byte[] digest;
        private int received;

        FragmentStage(UUID id, int length, byte[] digest) {
            this.id = id;
            encoded = new byte[length];
            this.digest = digest;
        }
    }

    private static final class Stream {
        private final HistoryRetrySchedule retry;
        private HistoryHead desired;
        private HistoryHead installed;
        private List<?> complete = List.of();
        private List<?> initial;
        private UUID continuation;
        private HistoryHead target;
        private HistoryRows<Object> publicRows = HistoryRows.empty();
        private HistoryRows<Object> stagedPublicRows;
        private HistoryRows<KnowledgeView> knowledge = HistoryRows.empty();
        private HistoryRows<KnowledgeView> stagedKnowledge;
        private HistoryRequestPayload pending;
        private FragmentStage fragment;

        Stream(LongSupplier clock) {
            retry = new HistoryRetrySchedule(clock, MAX_ATTEMPTS_PER_PAGE, RESPONSE_TIMEOUT, BUSY_DELAY, RESPONSE_TIMEOUT);
        }
    }

    private final LongSupplier clock;
    private final Consumer<HistoryRequestPayload> sender;
    private final Consumer<Map<Kind, List<?>>> installed;
    private final EnumMap<Kind, Stream> streams = new EnumMap<>(Kind.class);
    private final EnumMap<Kind, List<?>> visible = new EnumMap<>(Kind.class);
    private UUID match;
    private boolean observer;
    private boolean complete;
    private long nextRequest;

    HistoryTransferState(LongSupplier clock, Consumer<HistoryRequestPayload> sender,
            Consumer<Map<Kind, List<?>>> installed) {
        this.clock = clock;
        this.sender = sender;
        this.installed = installed;
    }

    void announce(UUID matchId, boolean observing, HistoryHead... heads) {
        if (!matchId.equals(match) || observer != observing) {
            clear();
            match = matchId;
            observer = observing;
        }
        boolean repin = checkpointComplete();
        for (var head : heads) {
            if (head == null || observer && head.kind() == Kind.KNOWLEDGE) continue;
            var stream = streams.computeIfAbsent(head.kind(), ignored -> new Stream(clock));
            if (!head.equals(stream.desired)) {
                if (stream.desired != null && !head.streamId().equals(stream.desired.streamId())) {
                    stream.continuation = null;
                    repin = true;
                }
                if (stream.retry.state() == HistoryRetrySchedule.State.TERMINAL) repin = true;
                stream.desired = head;
            }
        }
        startCheckpoint(repin);
    }

    UUID matchId() {
        return match;
    }

    boolean observing() {
        return observer;
    }

    boolean owns(UUID matchId, boolean observing) {
        return matchId.equals(match) && observer == observing && !streams.isEmpty();
    }

    Status status(UUID matchId) {
        if (!matchId.equals(match) || streams.isEmpty()) return Status.CURRENT;
        if (streams.values().stream().anyMatch(stream -> stream.retry.state() == HistoryRetrySchedule.State.TERMINAL)) {
            return Status.UNAVAILABLE;
        }
        return checkpointComplete() && streams.values().stream().allMatch(stream -> stream.desired.equals(stream.installed))
            ? Status.CURRENT : Status.LOADING;
    }

    <T> List<T> visible(Kind kind) {
        return values(visible, kind);
    }

    @SuppressWarnings("unchecked")
    static <T> List<T> values(Map<Kind, List<?>> snapshot, Kind kind) {
        return (List<T>) snapshot.getOrDefault(kind, List.of());
    }

    void clear() {
        match = null;
        observer = false;
        streams.clear();
        visible.clear();
        complete = false;
    }

    void poll() {
        for (var stream : streams.values()) {
            switch (stream.retry.poll()) {
                case NONE -> { }
                case RESEND -> send(stream, false);
                case DISCARD_ATTEMPT -> discardAttempt(stream);
                case RESTART -> startCheckpoint(true);
            }
        }
    }

    private void startCheckpoint(boolean repin) {
        for (var stream : streams.values()) {
            if ((repin || stream.target == null) && !stream.desired.equals(stream.target)) {
                discardAttempt(stream);
                stream.retry.cancel();
                stream.target = stream.desired;
            }
            if (stream.retry.state() == HistoryRetrySchedule.State.IDLE && !stream.target.equals(stream.installed)) start(stream);
        }
    }

    private void start(Stream stream) {
        if (stream.target.kind() == Kind.KNOWLEDGE) {
            stream.stagedKnowledge = stream.continuation == null ? HistoryRows.empty() : stream.knowledge;
        } else {
            stream.stagedPublicRows = stream.continuation == null ? HistoryRows.empty() : stream.publicRows;
        }
        request(stream, null);
    }

    private void request(Stream stream, UUID cursor) {
        stream.pending = new HistoryRequestPayload(match, stream.target, ++nextRequest, cursor,
            cursor == null ? stream.continuation : null);
        send(stream, true);
    }

    private void send(Stream stream, boolean first) {
        var request = stream.pending;
        if (request == null) throw new IllegalStateException("Missing pending history page");
        try {
            sender.accept(request);
        } catch (RuntimeException unavailable) {
            if (streams.get(request.head().kind()) == stream && stream.pending == request) {
                discardAttempt(stream);
                stream.retry.cooldown();
            }
            return;
        }
        if (first) stream.retry.pageSent();
    }

    void receive(HistoryPagePayload page, RegistryAccess access) {
        if (!page.matchId().equals(match)) return;
        var stream = streams.get(page.head().kind());
        if (stream == null || stream.pending == null || page.requestId() != stream.pending.requestId()
                || !page.head().equals(stream.target)) return;
        var completedRequest = stream.pending;
        switch (page.status()) {
            case BUSY -> stream.retry.busy();
            case RESET_REQUIRED -> {
                stream.continuation = null;
                discardAttempt(stream);
                if (!stream.desired.equals(stream.target)) {
                    startCheckpoint(true);
                } else if (completedRequest.cursor() != null || completedRequest.continuation() != null) {
                    start(stream);
                } else {
                    stream.retry.cooldown();
                }
            }
            case ENTRY_TOO_LARGE -> terminal(stream);
            case FRAGMENT, COMPLETE, MORE -> {
                try {
                    if (page.status() == HistoryPagePayload.Status.FRAGMENT) {
                        fragment(page, access, stream);
                    } else {
                        if (stream.fragment != null) throw new IllegalArgumentException("Incomplete history entry");
                        decode(page, access, stream);
                    }
                } catch (RuntimeException invalid) {
                    Veiled.LOGGER.warn("Invalid history content for {} head {} at revision {}",
                        page.head().kind(), page.head().streamId(), page.head().revision());
                    terminal(stream);
                    return;
                }
                if (page.nextCursor() != null) {
                    request(stream, page.nextCursor());
                } else {
                    finish(stream, page.continuation());
                }
            }
        }
    }

    private void finish(Stream stream, UUID continuation) {
        if (stream.target.kind() == Kind.KNOWLEDGE) {
            stream.knowledge = stream.stagedKnowledge;
            stream.complete = stream.knowledge;
        } else {
            stream.publicRows = stream.stagedPublicRows;
            stream.complete = stream.publicRows;
        }
        if (!complete && stream.initial == null) stream.initial = stream.complete;
        stream.installed = stream.target;
        stream.continuation = continuation;
        discardAttempt(stream);
        stream.retry.cancel();

        if (!checkpointComplete()) return;

        var initial = new EnumMap<Kind, List<?>>(Kind.class);
        streams.forEach((kind, finished) -> {
            visible.put(kind, finished.complete);
            if (!complete && !observer) initial.put(kind, finished.initial);
            finished.initial = null;
        });
        complete = true;
        installed.accept(initial);
        startCheckpoint(true);
    }

    private boolean checkpointComplete() {
        return streams.size() == (observer ? 2 : 3)
            && streams.values().stream().allMatch(stream -> stream.target.equals(stream.installed));
    }

    private void terminal(Stream stream) {
        boolean current = stream.target.equals(stream.desired);
        discardAttempt(stream);
        if (current) {
            stream.retry.terminal();
        } else {
            startCheckpoint(true);
        }
    }

    private static void discardAttempt(Stream stream) {
        stream.pending = null;
        stream.stagedPublicRows = null;
        stream.stagedKnowledge = null;
        stream.fragment = null;
    }

    private static void decode(HistoryPagePayload page, RegistryAccess access, Stream stream) {
        var bytes = Unpooled.wrappedBuffer(page.body());
        try {
            var body = new RegistryFriendlyByteBuf(bytes, access);
            int count = body.readInt();
            if (count < 0 || count > HistoryTransportLimits.PAGE_ROWS) throw new IllegalArgumentException("Invalid history row count");
            for (int row = 0; row < count; row++) decodeRow(body, page.head().kind(), stream);
            if (body.isReadable()) throw new IllegalArgumentException("Extra history page bytes");
        } finally {
            bytes.release();
        }
    }

    private static void decodeRow(RegistryFriendlyByteBuf body, Kind kind, Stream stream) {
        switch (kind) {
            case KNOWLEDGE -> {
                if (body.readBoolean()) stream.stagedKnowledge = stream.stagedKnowledge.removed(body.readUUID());
                if (body.readBoolean()) {
                    stream.stagedKnowledge = stream.stagedKnowledge.upserted(body.readUUID(), KnowledgeViewCodec.CODEC.decode(body));
                }
            }
            case PUBLIC_ACTIONS -> stream.stagedPublicRows = stream.stagedPublicRows.appended(PlayerGameViewCodec.publicAction(body));
            case PUBLIC_DECLARATIONS -> stream.stagedPublicRows = stream.stagedPublicRows.appended(PlayerGameViewCodec.publicDeclaration(body));
        }
    }

    private static void fragment(HistoryPagePayload page, RegistryAccess access, Stream stream) {
        var body = ByteBuffer.wrap(page.body());
        if (body.remaining() <= HistoryTransportLimits.FRAGMENT_HEADER_BYTES) {
            throw new IllegalArgumentException("Invalid history fragment size");
        }
        var id = new UUID(body.getLong(), body.getLong());
        int total = body.getInt();
        int offset = body.getInt();
        var digest = new byte[32];
        body.get(digest);
        if (total <= HistoryTransportLimits.PAGE_BYTES - Integer.BYTES || total > HistoryTransportLimits.ENTRY_BYTES
                || offset < 0 || offset > total || body.remaining() != Math.min(HistoryTransportLimits.FRAGMENT_BYTES, total - offset)) {
            throw new IllegalArgumentException("Invalid history fragment bounds");
        }
        if (stream.fragment == null) {
            if (offset != 0) throw new IllegalArgumentException("History fragment does not start at zero");
            stream.fragment = new FragmentStage(id, total, digest);
        }
        var fragment = stream.fragment;
        if (!fragment.id.equals(id) || fragment.encoded.length != total || fragment.received != offset
                || !Arrays.equals(fragment.digest, digest)) {
            throw new IllegalArgumentException("History fragment identity changed");
        }
        int length = body.remaining();
        body.get(fragment.encoded, offset, length);
        fragment.received += length;
        if (fragment.received == total) {
            if (!Arrays.equals(digest, com.google.common.hash.Hashing.sha256().hashBytes(fragment.encoded).asBytes())) {
                throw new IllegalArgumentException("History fragment checksum mismatch");
            }
            var bytes = Unpooled.wrappedBuffer(fragment.encoded);
            try {
                var row = new RegistryFriendlyByteBuf(bytes, access);
                decodeRow(row, page.head().kind(), stream);
                if (row.isReadable()) throw new IllegalArgumentException("Extra history fragment bytes");
            } finally {
                bytes.release();
            }
            stream.fragment = null;
        }
    }
}
