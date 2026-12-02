package net.methanium.veiled.network.payload.inventory;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Context;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

// Reads, or abandons, an earlier operation's receipt without ever executing it.
public record InventoryOutcomePayload(UUID nonce, Family family, Context context, UUID operationId, boolean abandon)
        implements CustomPacketPayload {
    public static final Type<InventoryOutcomePayload> TYPE = new Type<>(Veiled.id("inventory_outcome"));
    public static final StreamCodec<RegistryFriendlyByteBuf, InventoryOutcomePayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeUUID(value.nonce());
            buf.writeUUID(value.operationId());
            buf.writeBoolean(value.abandon());
            buf.writeEnum(value.family());
            RequestDeferredPayload.writeContext(buf, value.context());
        },
        buf -> {
            UUID nonce = buf.readUUID();
            UUID operation = buf.readUUID();
            boolean abandon = buf.readBoolean();
            return new InventoryOutcomePayload(nonce, buf.readEnum(Family.class), RequestDeferredPayload.readContext(buf), operation, abandon);
        });

    public InventoryOutcomePayload {
        Objects.requireNonNull(nonce);
        Objects.requireNonNull(operationId);
        if (!RequestDeferredPayload.accepts(family, context) || family == Family.READY || family == Family.INVENTORY_OUTCOME) {
            throw new IllegalArgumentException("Invalid inventory outcome query");
        }
    }

    @Override public Type<InventoryOutcomePayload> type() { return TYPE; }
}
