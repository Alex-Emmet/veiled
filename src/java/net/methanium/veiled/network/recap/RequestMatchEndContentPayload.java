package net.methanium.veiled.network.recap;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RequestMatchEndContentPayload(UUID room, UUID match, UUID admission, String contentHash) implements CustomPacketPayload {
    public static final Type<RequestMatchEndContentPayload> TYPE = new Type<>(Veiled.id("request_match_end_content_v1"));
    public RequestMatchEndContentPayload {
        if (!contentHash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid result identity");
    }
    public static final StreamCodec<RegistryFriendlyByteBuf, RequestMatchEndContentPayload> CODEC = StreamCodec.of((buf, value) -> {
        buf.writeUUID(value.room()); buf.writeUUID(value.match()); buf.writeBoolean(value.admission() != null);
        if (value.admission() != null) buf.writeUUID(value.admission());
        buf.writeUtf(value.contentHash(), 64);
    }, buf -> new RequestMatchEndContentPayload(buf.readUUID(), buf.readUUID(), buf.readBoolean() ? buf.readUUID() : null, buf.readUtf(64)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
