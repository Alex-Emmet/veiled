package net.methanium.veiled.network.payload.gameplay.action;

import io.netty.buffer.Unpooled;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class GameplayRequestProtocol {
    public enum Status { ACCEPTED, BUSY, STALE, REJECTED, FAULTED, ABANDONED, RETIRED, OUT_OF_ORDER }

    public record Scope(UUID nonce, long itemRequestMillis) implements CustomPacketPayload {
        public static final Type<Scope> TYPE = new Type<>(Veiled.id("gameplay_request_scope"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Scope> CODEC = StreamCodec.of(
            (buf, value) -> {
                buf.writeUUID(value.nonce());
                buf.writeLong(value.itemRequestMillis());
            }, buf -> new Scope(buf.readUUID(), buf.readLong()));
        @Override public Type<Scope> type() { return TYPE; }
    }

    public record Window(UUID nonce, UUID matchId, UUID token, int round,
            net.methanium.veiled.game.session.state.MatchPhase phase) implements CustomPacketPayload {
        public static final Type<Window> TYPE = new Type<>(Veiled.id("gameplay_request_window"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Window> CODEC = StreamCodec.of(
            (buf, value) -> {
                buf.writeUUID(value.nonce());
                buf.writeUUID(value.matchId());
                buf.writeUUID(value.token());
                buf.writeVarInt(value.round());
                buf.writeEnum(value.phase());
            }, buf -> new Window(buf.readUUID(), buf.readUUID(), buf.readUUID(), buf.readVarInt(),
                buf.readEnum(net.methanium.veiled.game.session.state.MatchPhase.class)));
        @Override public Type<Window> type() { return TYPE; }
    }

    public record Receipt(UUID nonce, long sequence, Status status, long expectedSequence, int retryTicks)
            implements CustomPacketPayload {
        public static final Type<Receipt> TYPE = new Type<>(Veiled.id("gameplay_request_receipt"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Receipt> CODEC = StreamCodec.of(
            (buf, value) -> {
                buf.writeUUID(value.nonce()); buf.writeVarLong(value.sequence()); buf.writeEnum(value.status());
                buf.writeVarLong(value.expectedSequence()); buf.writeVarInt(value.retryTicks());
            }, buf -> new Receipt(buf.readUUID(), buf.readVarLong(), buf.readEnum(Status.class), buf.readVarLong(), buf.readVarInt()));
        @Override public Type<Receipt> type() { return TYPE; }
    }

    public record Control(UUID nonce, long sequence, String fingerprint, boolean abandon) implements CustomPacketPayload {
        public Control {
            if (sequence < 1 || !fingerprint.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid gameplay control");
        }
        public static final Type<Control> TYPE = new Type<>(Veiled.id("gameplay_request_control"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Control> CODEC = StreamCodec.of(
            (buf, value) -> {
                buf.writeUUID(value.nonce()); buf.writeVarLong(value.sequence()); buf.writeUtf(value.fingerprint(), 64);
                buf.writeBoolean(value.abandon());
            }, buf -> new Control(buf.readUUID(), buf.readVarLong(), buf.readUtf(64), buf.readBoolean()));
        @Override public Type<Control> type() { return TYPE; }
    }

    public static <P extends CustomPacketPayload> String fingerprint(RegistryAccess registry,
            StreamCodec<RegistryFriendlyByteBuf, P> codec, P payload) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registry);
        try {
            buffer.writeIdentifier(payload.type().id());
            codec.encode(buffer, payload);
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(buffer.nioBuffer());
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        } finally {
            buffer.release();
        }
    }

    private GameplayRequestProtocol() {}
}
