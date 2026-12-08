package net.methanium.veiled.network.payload.gameplay.feedback;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record FingerprintResultPayload(UUID matchId, UUID itemId, List<UUID> holders)
        implements CustomPacketPayload {
    public static final Type<FingerprintResultPayload> TYPE = new Type<>(Veiled.id("fingerprint_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, FingerprintResultPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUUID(value.itemId());
            buf.writeVarInt(value.holders().size()); value.holders().forEach(buf::writeUUID); },
        buf -> { UUID match = buf.readUUID(); UUID item = buf.readUUID(); int count = buf.readVarInt();
            if (count < 0 || count > 3) throw new IllegalArgumentException("Invalid fingerprint count");
            List<UUID> holders = new ArrayList<>(count); for (int i = 0; i < count; i++) holders.add(buf.readUUID());
            return new FingerprintResultPayload(match, item, List.copyOf(holders)); });
    public FingerprintResultPayload { holders = List.copyOf(holders); }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
