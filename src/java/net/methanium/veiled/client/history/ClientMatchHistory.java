package net.methanium.veiled.client.history;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.network.ClientPayloadDispatch;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.network.codec.gameplay.KnowledgeViewCodec;
import net.methanium.veiled.network.codec.gameplay.PlayerGameViewCodec;
import net.methanium.veiled.network.history.HistoryHead;
import net.methanium.veiled.network.history.HistoryHead.Kind;
import net.methanium.veiled.network.history.HistoryPagePayload;
import net.methanium.veiled.network.history.HistoryRequestPayload;
import net.methanium.veiled.network.history.HistoryTransportLimits;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;
import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class ClientMatchHistory {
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
        private HistoryHead desired;
        private HistoryHead installed;
        private List<?> complete = List.of();
        private List<?> initial;
        private UUID continuation;
        private HistoryHead pinned;
        private final ArrayList<Object> stage = new ArrayList<>();
        private LinkedHashMap<UUID, KnowledgeView> knowledge = new LinkedHashMap<>();
        private LinkedHashMap<UUID, KnowledgeView> stagedKnowledge;
        private HistoryRequestPayload pending;
        private long retryAt;
        private FragmentStage fragment;
        private boolean failed;
    }

    private static final EnumMap<Kind, Stream> streams = new EnumMap<>(Kind.class);
    private static final EnumMap<Kind, List<?>> visible = new EnumMap<>(Kind.class);
    private static UUID match;
    private static boolean observer;
    private static boolean complete;
    private static long nextRequest;

    private ClientMatchHistory() {}

    public static void register() {
        ClientPayloadDispatch.register(HistoryPagePayload.TYPE, (payload, context) ->
            context.client().execute(() -> receive(payload, context.player().registryAccess())));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> tick());
    }

    public static void announce(UUID matchId, boolean observing, HistoryHead... heads) {
        if (!matchId.equals(match) || observer != observing) {
            clear();
            match = matchId;
            observer = observing;
        }
        for (var head : heads) {
            if (head == null) continue;
            var stream = streams.computeIfAbsent(head.kind(), ignored -> new Stream());
            if (head.equals(stream.desired)) continue;
            if (stream.desired != null && !head.streamId().equals(stream.desired.streamId())) {
                stream.pinned = null;
                stream.pending = null;
                stream.stage.clear();
                stream.continuation = null;
            }
            stream.desired = head;
            stream.failed = false;
            if (stream.pinned == null) start(stream);
        }
    }

    public static boolean participantStream(UUID matchId) {
        return matchId.equals(match) && !observer && !streams.isEmpty();
    }

    public enum Status { CURRENT, LOADING, UNAVAILABLE }

    public static Status status(UUID matchId) {
        if (!matchId.equals(match) || streams.isEmpty()) return Status.CURRENT;
        if (streams.values().stream().anyMatch(stream -> stream.failed)) return Status.UNAVAILABLE;
        return streams.size() == (observer ? 2 : 3)
            && streams.values().stream().allMatch(stream -> stream.desired.equals(stream.installed))
            ? Status.CURRENT : Status.LOADING;
    }

    public static PlayerGameView attach(PlayerGameView view) {
        if (!view.matchId().equals(match) || observer || streams.isEmpty()) return view;
        return view.withHistory(values(visible, Kind.KNOWLEDGE), values(visible, Kind.PUBLIC_ACTIONS),
            values(visible, Kind.PUBLIC_DECLARATIONS));
    }

    public static PublicMatchView attach(PublicMatchView view) {
        if (!view.matchId().equals(match) || !observer || streams.isEmpty()) return view;
        return view.withHistory(values(visible, Kind.PUBLIC_ACTIONS), values(visible, Kind.PUBLIC_DECLARATIONS));
    }

    @SuppressWarnings("unchecked")
    private static <T> List<T> values(EnumMap<Kind, List<?>> snapshot, Kind kind) {
        return (List<T>) snapshot.getOrDefault(kind, List.of());
    }

    public static void observerEnded() {
        if (observer) clear();
    }

    public static void clear() {
        match = null;
        streams.clear();
        visible.clear();
        complete = false;
    }

    private static void tick() {
        long now = System.nanoTime();
        for (var stream : streams.values()) {
            if (stream.pending != null && now - stream.retryAt >= 0) send(stream);
        }
    }

    private static void start(Stream stream) {
        stream.pinned = stream.desired;
        stream.stage.clear();
        stream.fragment = null;
        if (stream.pinned.kind() == Kind.KNOWLEDGE) {
            stream.stagedKnowledge = stream.continuation == null ? new LinkedHashMap<>() : new LinkedHashMap<>(stream.knowledge);
        } else if (stream.continuation != null) {
            stream.stage.addAll(stream.complete);
        }
        request(stream, null);
    }

    private static void request(Stream stream, UUID cursor) {
        stream.pending = new HistoryRequestPayload(match, stream.pinned, ++nextRequest, cursor,
            cursor == null ? stream.continuation : null);
        send(stream);
    }

    private static void send(Stream stream) {
        if (ClientPlayNetworking.canSend(HistoryRequestPayload.TYPE)) ClientPlayNetworking.send(stream.pending);
        stream.retryAt = System.nanoTime() + java.time.Duration.ofSeconds(2).toNanos();
    }

    private static void receive(HistoryPagePayload page, RegistryAccess access) {
        if (!page.matchId().equals(match)) return;
        var stream = streams.get(page.head().kind());
        if (stream == null || stream.pending == null || page.requestId() != stream.pending.requestId()
                || !page.head().equals(stream.pinned)) return;
        var completedRequest = stream.pending;
        stream.pending = null;
        switch (page.status()) {
            case BUSY -> {
                stream.pending = completedRequest;
                stream.retryAt = System.nanoTime() + java.time.Duration.ofMillis(250).toNanos();
            }
            case RESET_REQUIRED -> {
                stream.continuation = null;
                if (!stream.desired.equals(stream.pinned) || completedRequest.cursor() != null
                        || completedRequest.continuation() != null) start(stream);
                else stream.pinned = null;
            }
            case ENTRY_TOO_LARGE -> failed(stream);
            case FRAGMENT -> {
                try {
                    fragment(page, access, stream);
                    request(stream, page.nextCursor());
                } catch (IllegalArgumentException | IndexOutOfBoundsException invalid) {
                    failed(stream);
                }
            }
            case COMPLETE, MORE -> {
                try {
                    if (stream.fragment != null) throw new IllegalArgumentException("Incomplete history entry");
                    decode(page, access, stream);
                } catch (IllegalArgumentException | IndexOutOfBoundsException invalid) {
                    failed(stream);
                    return;
                }
                if (page.status() == HistoryPagePayload.Status.MORE) {
                    request(stream, page.nextCursor());
                    return;
                }
                if (page.head().kind() == Kind.KNOWLEDGE) {
                    stream.knowledge = stream.stagedKnowledge;
                    stream.stagedKnowledge = null;
                    stream.complete = List.copyOf(stream.knowledge.values());
                } else {
                    stream.complete = List.copyOf(stream.stage);
                }
                if (!complete && stream.initial == null) stream.initial = stream.complete;
                stream.stage.clear();
                stream.installed = stream.pinned;
                stream.continuation = page.continuation();
                stream.pinned = null;
                if (!stream.desired.equals(stream.installed)) start(stream);
                install();
            }
        }
    }

    private static void install() {
        if (streams.size() != (observer ? 2 : 3) || streams.values().stream().anyMatch(stream -> !stream.desired.equals(stream.installed))) return;
        streams.forEach((kind, stream) -> visible.put(kind, stream.complete));
        if (observer) {
            ClientAudienceState.historyUpdated();
        } else {
            var current = ClientGameState.view();
            PlayerGameView initial = null;
            if (!complete && current != null) {
                var snapshot = new EnumMap<Kind, List<?>>(Kind.class);
                streams.forEach((kind, stream) -> snapshot.put(kind, stream.initial));
                initial = current.withHistory(values(snapshot, Kind.KNOWLEDGE), values(snapshot, Kind.PUBLIC_ACTIONS),
                    values(snapshot, Kind.PUBLIC_DECLARATIONS));
            }
            ClientGameState.historyUpdated(initial);
        }
        complete = true;
        streams.values().forEach(stream -> stream.initial = null);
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
                if (body.readBoolean()) stream.stagedKnowledge.remove(body.readUUID());
                if (body.readBoolean()) stream.stagedKnowledge.put(body.readUUID(), KnowledgeViewCodec.CODEC.decode(body));
            }
            case PUBLIC_ACTIONS -> stream.stage.add(PlayerGameViewCodec.publicAction(body));
            case PUBLIC_DECLARATIONS -> stream.stage.add(PlayerGameViewCodec.publicDeclaration(body));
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

    private static void failed(Stream stream) {
        stream.pinned = null;
        stream.stage.clear();
        stream.stagedKnowledge = null;
        stream.fragment = null;
        stream.failed = true;
    }

}
