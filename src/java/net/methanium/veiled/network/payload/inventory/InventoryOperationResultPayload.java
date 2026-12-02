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

// Terminal transport outcome of one inventory operation; item outcomes stay owned by the item application.
public record InventoryOperationResultPayload(Family family, Context context, UUID operationId, Status status,
        String messageKey) implements CustomPacketPayload {
    public enum Status { COMPLETED, REJECTED, STALE, FAULTED, ABANDONED, UNKNOWN }

    public record Outcome(Status status, String messageKey) {
        public static final Outcome COMPLETED = new Outcome(Status.COMPLETED, null);
        public static final Outcome STALE = new Outcome(Status.STALE, "error.veiled.inventory.stale");

        public Outcome {
            Objects.requireNonNull(status);
        }

        public static Outcome rejected(String messageKey) {
            return new Outcome(Status.REJECTED, messageKey);
        }
    }

    public static final Type<InventoryOperationResultPayload> TYPE = new Type<>(Veiled.id("inventory_operation_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, InventoryOperationResultPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeEnum(value.family());
            RequestDeferredPayload.writeContext(buf, value.context());
            buf.writeUUID(value.operationId());
            buf.writeEnum(value.status());
            buf.writeBoolean(value.messageKey() != null);
            if (value.messageKey() != null) buf.writeUtf(value.messageKey(), 128);
        },
        buf -> new InventoryOperationResultPayload(buf.readEnum(Family.class), RequestDeferredPayload.readContext(buf),
            buf.readUUID(), buf.readEnum(Status.class), buf.readBoolean() ? buf.readUtf(128) : null));

    public InventoryOperationResultPayload {
        Objects.requireNonNull(operationId);
        Objects.requireNonNull(status);
        if (!RequestDeferredPayload.accepts(family, context) || family == Family.READY
                || messageKey != null && (messageKey.isBlank() || messageKey.length() > 128)) {
            throw new IllegalArgumentException("Invalid inventory operation result");
        }
    }

    @Override public Type<InventoryOperationResultPayload> type() { return TYPE; }
}
