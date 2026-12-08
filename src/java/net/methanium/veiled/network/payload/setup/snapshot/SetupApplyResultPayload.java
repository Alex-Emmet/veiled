package net.methanium.veiled.network.payload.setup.snapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SetupApplyResultPayload(UUID roomEpoch, UUID operationId, Status status, long configRevision, String errorKey, List<String> errorArguments)
        implements CustomPacketPayload {
    public SetupApplyResultPayload {
        errorArguments=List.copyOf(errorArguments);
        if (errorArguments.size()>8 || errorArguments.stream().anyMatch(value -> value.length()>256))
            throw new IllegalArgumentException("Setup error argument limit");
    }
    public SetupApplyResultPayload(UUID roomEpoch,UUID operationId,Status status,long configRevision,String errorKey) {
        this(roomEpoch,operationId,status,configRevision,errorKey,List.of());
    }
    public enum Status { APPLIED, CONFLICT, INVALID, FORBIDDEN, NOT_WAITING }
    public static final Type<SetupApplyResultPayload> TYPE = new Type<>(Veiled.id("setup_apply_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SetupApplyResultPayload> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeUUID(p.roomEpoch()); buf.writeUUID(p.operationId());
            buf.writeByte(switch (p.status()) { case APPLIED -> 0; case CONFLICT -> 1; case INVALID -> 2; case FORBIDDEN -> 3; case NOT_WAITING -> 4; });
            buf.writeVarLong(p.configRevision()); buf.writeUtf(p.errorKey(), 256);
            buf.writeVarInt(p.errorArguments().size());
            for (var argument:p.errorArguments()) buf.writeUtf(argument,256);
        }, buf -> {
            UUID epoch = buf.readUUID(), operation = buf.readUUID();
            var status = switch (buf.readUnsignedByte()) {
                case 0 -> Status.APPLIED; case 1 -> Status.CONFLICT; case 2 -> Status.INVALID;
                case 3 -> Status.FORBIDDEN; case 4 -> Status.NOT_WAITING;
                default -> throw new IllegalArgumentException("Unknown setup result");
            };
            long revision = buf.readVarLong();
            if (revision < 0) throw new IllegalArgumentException("Negative config revision");
            String error=buf.readUtf(256);
            int count=buf.readVarInt();
            if (count<0 || count>8) throw new IllegalArgumentException("Setup error argument limit");
            var arguments=new ArrayList<String>(count);
            for (int i=0;i<count;i++) arguments.add(buf.readUtf(256));
            return new SetupApplyResultPayload(epoch, operation, status, revision, error,arguments);
        });
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
