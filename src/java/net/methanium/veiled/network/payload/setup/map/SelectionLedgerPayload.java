package net.methanium.veiled.network.payload.setup.map;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class SelectionLedgerPayload {
    private SelectionLedgerPayload() {}

    public record Discover(UUID roomEpoch, UUID requestId) implements CustomPacketPayload {
        public Discover {
            Objects.requireNonNull(roomEpoch);
            Objects.requireNonNull(requestId);
        }

        public static final Type<Discover> TYPE = new Type<>(Veiled.id("discover_map_selection_ledger"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Discover> CODEC = StreamCodec.of((buf, request) -> {
            buf.writeUUID(request.roomEpoch());
            buf.writeUUID(request.requestId());
        }, buf -> new Discover(buf.readUUID(), buf.readUUID()));

        @Override public Type<Discover> type() { return TYPE; }
    }

    public record Discovered(Discover request, UUID scope, long epoch) implements CustomPacketPayload {
        public Discovered {
            Objects.requireNonNull(request);
            Objects.requireNonNull(scope);
            if (epoch < 0) throw new IllegalArgumentException("Negative selection ledger epoch");
        }

        public static final Type<Discovered> TYPE = new Type<>(Veiled.id("map_selection_ledger"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Discovered> CODEC = StreamCodec.of((buf, reply) -> {
            Discover.CODEC.encode(buf, reply.request());
            buf.writeUUID(reply.scope());
            buf.writeVarLong(reply.epoch());
        }, buf -> new Discovered(Discover.CODEC.decode(buf), buf.readUUID(), buf.readVarLong()));

        @Override public Type<Discovered> type() { return TYPE; }
    }

    public record Refresh(UUID roomEpoch, UUID scope, long expectedEpoch, UUID refreshId) implements CustomPacketPayload {
        public Refresh {
            Objects.requireNonNull(roomEpoch);
            Objects.requireNonNull(scope);
            Objects.requireNonNull(refreshId);
            if (expectedEpoch < 0) throw new IllegalArgumentException("Negative selection ledger epoch");
        }

        public static final Type<Refresh> TYPE = new Type<>(Veiled.id("refresh_map_selection_ledger"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Refresh> CODEC = StreamCodec.of((buf, request) -> {
            buf.writeUUID(request.roomEpoch());
            buf.writeUUID(request.scope());
            buf.writeVarLong(request.expectedEpoch());
            buf.writeUUID(request.refreshId());
        }, buf -> new Refresh(buf.readUUID(), buf.readUUID(), buf.readVarLong(), buf.readUUID()));

        @Override public Type<Refresh> type() { return TYPE; }
    }

    public record RefreshResult(Refresh request, Status status, long currentEpoch) implements CustomPacketPayload {
        public enum Status { REFRESHED, STALE_SCOPE, STALE_EPOCH, BUSY, OPERATION_REUSED, EXHAUSTED }

        public RefreshResult {
            Objects.requireNonNull(request);
            Objects.requireNonNull(status);
            long previous = request.expectedEpoch();
            if (currentEpoch < 0 || switch (status) {
                case REFRESHED -> previous == Long.MAX_VALUE || currentEpoch != previous + 1;
                case STALE_EPOCH -> currentEpoch == previous;
                default -> currentEpoch != previous;
            }) throw new IllegalArgumentException("Invalid selection ledger refresh result");
        }

        public static final Type<RefreshResult> TYPE = new Type<>(Veiled.id("refresh_map_selection_ledger_result"));
        public static final StreamCodec<RegistryFriendlyByteBuf, RefreshResult> CODEC = StreamCodec.of((buf, reply) -> {
            Refresh.CODEC.encode(buf, reply.request());
            buf.writeEnum(reply.status());
            buf.writeVarLong(reply.currentEpoch());
        }, buf -> new RefreshResult(Refresh.CODEC.decode(buf), buf.readEnum(Status.class), buf.readVarLong()));

        @Override public Type<RefreshResult> type() { return TYPE; }
    }
}
