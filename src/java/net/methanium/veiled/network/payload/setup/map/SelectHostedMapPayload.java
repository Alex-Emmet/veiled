package net.methanium.veiled.network.payload.setup.map;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SelectHostedMapPayload(UUID roomEpoch, SelectionStamp stamp, long expectedSelectionRevision,
        long expectedConfigRevision, String releaseId, InstalledMapSelection selection, boolean clearOverrides) implements CustomPacketPayload {
    public SelectHostedMapPayload {
        Objects.requireNonNull(roomEpoch);
        Objects.requireNonNull(stamp);
        Objects.requireNonNull(selection);
        PackagePaths.requireId(releaseId);
        if (expectedSelectionRevision < 0 || expectedConfigRevision < 0) throw new IllegalArgumentException("Negative selection revision");
    }

    public static final Type<SelectHostedMapPayload> TYPE = new Type<>(Veiled.id("select_hosted_map"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SelectHostedMapPayload> CODEC = StreamCodec.of((buf, command) -> {
        buf.writeUUID(command.roomEpoch());
        SelectionStamp.CODEC.encode(buf, command.stamp());
        buf.writeVarLong(command.expectedSelectionRevision());
        buf.writeVarLong(command.expectedConfigRevision());
        buf.writeUtf(command.releaseId(), 128);
        buf.writeUtf(command.selection().archiveSha256(), 64);
        buf.writeUtf(command.selection().mapId(), 128);
        buf.writeVarLong(command.selection().metadataRevision());
        buf.writeUtf(command.selection().worldTemplateId(), 128);
        buf.writeVarLong(command.selection().artifactRevision());
        buf.writeBoolean(command.clearOverrides());
    }, buf -> new SelectHostedMapPayload(buf.readUUID(), SelectionStamp.CODEC.decode(buf), buf.readVarLong(), buf.readVarLong(), buf.readUtf(128),
        new InstalledMapSelection(buf.readUtf(64), buf.readUtf(128), buf.readVarLong(), buf.readUtf(128), buf.readVarLong()), buf.readBoolean()));

    @Override public Type<SelectHostedMapPayload> type() { return TYPE; }

    public record Result(UUID roomEpoch, SelectionStamp stamp, Kind kind, SetupApplyResultPayload terminal,
            String diagnostic) implements CustomPacketPayload {
        public enum Kind { TERMINAL, IN_PROGRESS, RETRY_LATER, REFRESH_REQUIRED, STALE_SCOPE, OPERATION_REUSED }

        public Result {
            Objects.requireNonNull(roomEpoch);
            Objects.requireNonNull(stamp);
            Objects.requireNonNull(kind);
            Objects.requireNonNull(diagnostic);
            if (diagnostic.length() > 256 || (kind == Kind.TERMINAL) != (terminal != null))
                throw new IllegalArgumentException("Invalid selection result");
            if (terminal != null && (!roomEpoch.equals(terminal.roomEpoch()) || !stamp.operation().equals(terminal.operationId())
                    || terminal.configRevision() < 0 || terminal.errorKey().length() > 256 || !diagnostic.isEmpty()
                    || switch (terminal.status()) {
                        case APPLIED, CONFLICT, INVALID -> false;
                        default -> true;
                    })) throw new IllegalArgumentException("Mismatched selection terminal result");
        }

        public static final Type<Result> TYPE = new Type<>(Veiled.id("select_hosted_map_result"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Result> CODEC = StreamCodec.of((buf, reply) -> {
            buf.writeUUID(reply.roomEpoch());
            SelectionStamp.CODEC.encode(buf, reply.stamp());
            buf.writeEnum(reply.kind());
            if (reply.kind() == Kind.TERMINAL) SetupApplyResultPayload.CODEC.encode(buf, reply.terminal());
            else buf.writeUtf(reply.diagnostic(), 256);
        }, buf -> {
            var roomEpoch = buf.readUUID();
            var stamp = SelectionStamp.CODEC.decode(buf);
            var kind = buf.readEnum(Kind.class);
            return kind == Kind.TERMINAL
                ? new Result(roomEpoch, stamp, kind, SetupApplyResultPayload.CODEC.decode(buf), "")
                : new Result(roomEpoch, stamp, kind, null, buf.readUtf(256));
        });

        @Override public Type<Result> type() { return TYPE; }
    }
}
