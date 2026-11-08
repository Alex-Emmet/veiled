package net.methanium.veiled.network.payload.setup;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SetupApplyResultPayload(UUID roomEpoch, UUID operationId, Status status, long configRevision, String errorKey)
        implements CustomPacketPayload {
    public enum Status { APPLIED, CONFLICT, INVALID, FORBIDDEN, NOT_WAITING }
    public static final Type<SetupApplyResultPayload> TYPE = new Type<>(Veiled.id("setup_apply_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SetupApplyResultPayload> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeUUID(p.roomEpoch()); buf.writeUUID(p.operationId());
            buf.writeByte(switch (p.status()) { case APPLIED -> 0; case CONFLICT -> 1; case INVALID -> 2; case FORBIDDEN -> 3; case NOT_WAITING -> 4; });
            buf.writeVarLong(p.configRevision()); buf.writeUtf(p.errorKey(), 256);
        }, buf -> {
            UUID epoch = buf.readUUID(), operation = buf.readUUID();
            var status = switch (buf.readUnsignedByte()) {
                case 0 -> Status.APPLIED; case 1 -> Status.CONFLICT; case 2 -> Status.INVALID;
                case 3 -> Status.FORBIDDEN; case 4 -> Status.NOT_WAITING;
                default -> throw new IllegalArgumentException("Unknown setup result");
            };
            long revision = buf.readVarLong();
            if (revision < 0) throw new IllegalArgumentException("Negative config revision");
            return new SetupApplyResultPayload(epoch, operation, status, revision, buf.readUtf(256));
        });
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
