package net.methanium.veiled.server.connection.history;

import io.netty.buffer.Unpooled;
import java.nio.ByteBuffer;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.network.history.HistoryTransportLimits;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.network.codec.gameplay.KnowledgeViewCodec;
import net.methanium.veiled.network.codec.gameplay.PlayerGameViewCodec;
import net.methanium.veiled.network.history.HistoryHead;
import net.methanium.veiled.network.history.HistoryPagePayload;
import net.methanium.veiled.network.history.HistoryPagePayload.Status;
import net.methanium.veiled.network.history.HistoryRequestPayload;
import net.methanium.veiled.network.projection.gameplay.PlayerViewService;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;

public final class MatchHistoryReader {
    private record Publication(HistoryHead head, long sourceRevision) {}

    private static final class Fragment {
        private final UUID id = UUID.randomUUID();
        private final long entry;
        private final byte[] encoded;
        private final byte[] digest;
        private int offset;

        Fragment(long entry, RegistryFriendlyByteBuf row) {
            this.entry = entry;
            encoded = new byte[row.readableBytes()];
            row.readBytes(encoded);
            digest = com.google.common.hash.Hashing.sha256().hashBytes(encoded).asBytes();
        }
    }

    private static final class StreamState {
        private final UUID secret = UUID.randomUUID();
        private Publication announced;
        private Publication pending;
        private Publication pinned;
        private long fromRevision;
        private Publication completed;
        private UUID continuation;
        private UUID cursor;
        private long after;
        private long expiresAt;
        private HistoryRequestPayload lastRequest;
        private HistoryPagePayload lastResponse;
        private Fragment fragment;
    }

    private record Connection(ServerPlayer owner, EnumMap<HistoryHead.Kind, StreamState> streams) {
        Connection(ServerPlayer owner) { this(owner, new EnumMap<>(HistoryHead.Kind.class)); }
    }

    private final GameSession session;
    private final Map<UUID, Connection> connections = new HashMap<>();
    private long sampledTick = Long.MIN_VALUE;
    private int admitted;

    public MatchHistoryReader(GameSession session) {
        this.session = session;
    }

    public HistoryHead prepare(ServerPlayer player, HistoryHead.Kind kind) {
        var connection = connections.compute(player.getUUID(), (id, existing) ->
            existing != null && existing.owner() == player ? existing : new Connection(player));
        var stream = connection.streams().computeIfAbsent(kind, ignored -> new StreamState());
        long revision = sourceRevision(player, kind);
        if (stream.announced != null && stream.announced.sourceRevision() == revision) {
            return stream.announced.head();
        }
        var old = stream.announced == null
            ? new HistoryHead(UUID.randomUUID(), kind, 1)
            : new HistoryHead(stream.announced.head().streamId(), kind, Math.incrementExact(stream.announced.head().revision()));
        stream.pending = new Publication(old, revision);
        return old;
    }

    public void announced(ServerPlayer player, HistoryHead head) {
        var stream = stream(player, head.kind());
        if (stream != null && stream.pending != null && stream.pending.head().equals(head)) {
            stream.announced = stream.pending;
            stream.pending = null;
            if (head.kind() == HistoryHead.Kind.KNOWLEDGE) pruneKnowledge(player, stream);
        }
    }

    public void forget(UUID player) {
        connections.remove(player);
    }

    public HistoryPagePayload read(ServerPlayer player, HistoryRequestPayload request) {
        var stream = stream(player, request.head().kind());
        if (!request.matchId().equals(session.matchId().value()) || stream == null || stream.announced == null) {
            return reply(request, null, Status.RESET_REQUIRED, null, new byte[0]);
        }
        long tick = player.level().getServer().getTickCount();
        if (tick < stream.expiresAt && request.equals(stream.lastRequest)) return stream.lastResponse;
        if (sampledTick != tick) {
            sampledTick = tick;
            admitted = 0;
        }
        if (admitted >= HistoryTransportLimits.REQUESTS_PER_TICK) return reply(request, null, Status.BUSY, null, new byte[0]);
        admitted++;

        if (request.cursor() == null) {
            if (!request.head().equals(stream.announced.head())) return reply(request, null, Status.RESET_REQUIRED, null, new byte[0]);
            long basis = 0;
            if (request.continuation() != null) {
                if (!request.continuation().equals(stream.continuation) || stream.completed == null) {
                    return reply(request, null, Status.RESET_REQUIRED, null, new byte[0]);
                }
                basis = stream.completed.sourceRevision();
            }
            stream.pinned = stream.announced;
            stream.fromRevision = basis;
            stream.after = basis;
            stream.fragment = null;
        } else if (stream.pinned == null || tick >= stream.expiresAt
                || request.continuation() != null
                || !request.head().equals(stream.pinned.head()) || !request.cursor().equals(stream.cursor)) {
            return reply(request, null, Status.RESET_REQUIRED, null, new byte[0]);
        }
        stream.expiresAt = tick + HistoryTransportLimits.LEASE_TICKS;
        var page = encode(player, request, stream);
        stream.lastRequest = request;
        stream.lastResponse = page;
        stream.cursor = page.nextCursor();
        if (page.status() == Status.COMPLETE) {
            stream.completed = stream.pinned;
            stream.continuation = page.continuation();
        }
        if (stream.cursor == null) {
            stream.pinned = null;
            stream.fragment = null;
        }
        if (request.head().kind() == HistoryHead.Kind.KNOWLEDGE) pruneKnowledge(player, stream);
        return page;
    }

    private HistoryPagePayload encode(ServerPlayer player, HistoryRequestPayload request, StreamState stream) {
        if (stream.fragment != null) return fragment(request, stream);
        var bytes = Unpooled.buffer(256, HistoryTransportLimits.PAGE_BYTES);
        var rowBytes = Unpooled.buffer(256, HistoryTransportLimits.ENTRY_BYTES);
        try {
            var body = new RegistryFriendlyByteBuf(bytes, player.registryAccess());
            var row = new RegistryFriendlyByteBuf(rowBytes, player.registryAccess());
            body.writeInt(0);
            int count = 0;
            for (int scanned = 0; scanned < HistoryTransportLimits.SCAN_ROWS && count < HistoryTransportLimits.PAGE_ROWS; scanned++) {
                row.clear();
                long next;
                try {
                    next = nextRow(player, stream, row);
                } catch (IllegalArgumentException | IndexOutOfBoundsException | io.netty.handler.codec.EncoderException tooLarge) {
                    if (count == 0) return reply(request, null, Status.ENTRY_TOO_LARGE, null, new byte[0]);
                    break;
                }
                if (next == 0) return data(request, null, Status.COMPLETE, body, count);
                if (row.readableBytes() > HistoryTransportLimits.PAGE_BYTES - body.writerIndex()) {
                    if (count > 0) break;
                    stream.fragment = new Fragment(next, row);
                    return fragment(request, stream);
                }
                if (row.isReadable()) {
                    body.writeBytes(row);
                    count++;
                }
                stream.after = next;
            }
            return data(request, UUID.randomUUID(), Status.MORE, body, count);
        } finally {
            rowBytes.release();
            bytes.release();
        }
    }

    private static HistoryPagePayload fragment(HistoryRequestPayload request, StreamState stream) {
        var fragment = stream.fragment;
        int length = Math.min(HistoryTransportLimits.FRAGMENT_BYTES, fragment.encoded.length - fragment.offset);
        var body = ByteBuffer.allocate(HistoryTransportLimits.FRAGMENT_HEADER_BYTES + length);
        body.putLong(fragment.id.getMostSignificantBits()).putLong(fragment.id.getLeastSignificantBits());
        body.putInt(fragment.encoded.length).putInt(fragment.offset).put(fragment.digest);
        body.put(fragment.encoded, fragment.offset, length);
        fragment.offset += length;
        if (fragment.offset == fragment.encoded.length) {
            stream.after = fragment.entry;
            stream.fragment = null;
        }
        return reply(request, UUID.randomUUID(), Status.FRAGMENT, null, body.array());
    }

    private long nextRow(ServerPlayer player, StreamState stream, RegistryFriendlyByteBuf row) {
        long head = stream.pinned.sourceRevision();
        long after = stream.after;
        return switch (stream.pinned.head().kind()) {
            case KNOWLEDGE -> {
                var history = session.player(player.getUUID()).knowledge().history();
                if (stream.fromRevision > 0) yield nextKnowledgeChange(stream, row, history, head, after);
                var next = history.nextRowAfter(after, head);
                if (next == null) yield 0;
                if (next.visibleAt(head)) {
                    row.writeBoolean(false);
                    row.writeBoolean(true);
                    writeKnowledgeRow(stream, row, next);
                }
                yield next.id();
            }
            case PUBLIC_ACTIONS -> {
                if (after >= head) yield 0;
                var action = session.ledger().publicActionsAfter((int) after, (int) head, 1).getFirst();
                PlayerGameViewCodec.publicAction(row, PlayerViewService.publicActionView(action));
                yield after + 1;
            }
            case PUBLIC_DECLARATIONS -> {
                if (after >= head) yield 0;
                var declaration = session.ledger().publicDeclarationsAfter((int) after, (int) head, 1).getFirst();
                PlayerGameViewCodec.publicDeclaration(row, declaration);
                yield after + 1;
            }
        };
    }

    private static long nextKnowledgeChange(StreamState stream, RegistryFriendlyByteBuf row,
            net.methanium.veiled.game.knowledge.information.delivery.KnowledgeDeliveryHistory history, long head, long after) {
        var change = history.nextEndpointChangeAfter(stream.fromRevision, after, head);
        if (change == null) return 0;
        boolean remove = change.removedId() != null;
        boolean add = change.added() != null;
        if (remove || add) {
            row.writeBoolean(remove);
            if (remove) row.writeUUID(alias(stream.secret, change.removedId()));
            row.writeBoolean(add);
            if (add) writeKnowledgeRow(stream, row, change.added());
        }
        return change.revision();
    }

    private static void writeKnowledgeRow(StreamState stream, RegistryFriendlyByteBuf buffer,
            net.methanium.veiled.game.knowledge.information.delivery.KnowledgeDeliveryHistory.Row row) {
        buffer.writeUUID(alias(stream.secret, row.id()));
        KnowledgeViewCodec.CODEC.encode(buffer, PlayerViewService.knowledgeView(row.value()));
    }

    private static UUID alias(UUID secret, long entry) {
        return UUID.nameUUIDFromBytes(ByteBuffer.allocate(24).putLong(secret.getMostSignificantBits())
            .putLong(secret.getLeastSignificantBits()).putLong(entry).array());
    }

    private static HistoryPagePayload data(HistoryRequestPayload request, UUID cursor, Status status,
            RegistryFriendlyByteBuf body, int count) {
        body.setInt(0, count);
        var bytes = new byte[body.readableBytes()];
        body.readBytes(bytes);
        return reply(request, cursor, status, status == Status.COMPLETE ? UUID.randomUUID() : null, bytes);
    }

    private static HistoryPagePayload reply(HistoryRequestPayload request, UUID cursor, Status status,
            UUID continuation, byte[] body) {
        return new HistoryPagePayload(request.matchId(), request.head(), request.requestId(), cursor, status, continuation, body);
    }

    private StreamState stream(ServerPlayer player, HistoryHead.Kind kind) {
        var connection = connections.get(player.getUUID());
        return connection == null || connection.owner() != player ? null : connection.streams().get(kind);
    }

    private long sourceRevision(ServerPlayer player, HistoryHead.Kind kind) {
        return switch (kind) {
            case KNOWLEDGE -> session.player(player.getUUID()).knowledge().history().revision();
            case PUBLIC_ACTIONS -> session.ledger().publicActionRevision();
            case PUBLIC_DECLARATIONS -> session.ledger().publicDeclarationRevision();
        };
    }

    private void pruneKnowledge(ServerPlayer player, StreamState stream) {
        var history = session.player(player.getUUID()).knowledge().history();
        long hardFloor = Math.max(0, stream.announced.sourceRevision() - HistoryTransportLimits.RETAINED_REVISIONS);
        if (stream.completed != null && stream.completed.sourceRevision() < hardFloor) {
            stream.completed = null;
            stream.continuation = null;
        }
        if (stream.pinned != null && (stream.pinned.sourceRevision() < hardFloor
                || stream.fromRevision > 0 && stream.fromRevision < hardFloor || player.level().getServer().getTickCount() >= stream.expiresAt)) {
            stream.pinned = null;
            stream.cursor = null;
            stream.lastRequest = null;
            stream.lastResponse = null;
            stream.fragment = null;
        }
        long floor = stream.announced.sourceRevision();
        if (stream.completed != null) floor = Math.min(floor, stream.completed.sourceRevision());
        if (stream.pinned != null) {
            floor = Math.min(floor, stream.pinned.sourceRevision());
            if (stream.fromRevision > 0) floor = Math.min(floor, stream.fromRevision);
        }
        history.pruneRetiredThrough(floor);
        history.pruneChangesThrough(floor);
    }
}
