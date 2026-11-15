package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RequestVeiledInventoryPayload(UUID matchId, UUID requestId) implements CustomPacketPayload {
    public static final Type<RequestVeiledInventoryPayload> TYPE = new Type<>(Veiled.id("request_inventory"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RequestVeiledInventoryPayload> CODEC =
        StreamCodec.of((buf, payload) -> { buf.writeUUID(payload.matchId()); buf.writeUUID(payload.requestId()); },
            buf -> new RequestVeiledInventoryPayload(buf.readUUID(), buf.readUUID()));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
