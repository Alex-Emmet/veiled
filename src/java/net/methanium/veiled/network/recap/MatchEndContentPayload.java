package net.methanium.veiled.network.recap;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.presentation.recap.ending.MatchEndPlan;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record MatchEndContentPayload(UUID room, UUID match, UUID admission, String contentHash, byte[] content) implements CustomPacketPayload {
    public static final Type<MatchEndContentPayload> TYPE = new Type<>(Veiled.id("match_end_content_v1"));
    public MatchEndContentPayload {
        content = content.clone();
        if (content.length == 0 || content.length > MatchEndPlan.MAX_BYTES || !contentHash.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Invalid match-end content");
    }
    @Override public byte[] content() { return content.clone(); }
    public static final StreamCodec<RegistryFriendlyByteBuf, MatchEndContentPayload> CODEC = StreamCodec.of((buf, value) -> {
        buf.writeUUID(value.room()); buf.writeUUID(value.match()); buf.writeBoolean(value.admission() != null);
        if (value.admission() != null) buf.writeUUID(value.admission());
        buf.writeUtf(value.contentHash(), 64); buf.writeByteArray(value.content());
    }, buf -> new MatchEndContentPayload(buf.readUUID(), buf.readUUID(), buf.readBoolean() ? buf.readUUID() : null,
        buf.readUtf(64), buf.readByteArray(MatchEndPlan.MAX_BYTES)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
