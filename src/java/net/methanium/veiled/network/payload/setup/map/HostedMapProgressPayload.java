package net.methanium.veiled.network.payload.setup.map;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.hosting.catalogue.archive.PackageWorkPhase;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record HostedMapProgressPayload(UUID epoch, long revision, UUID jobId, String releaseId, String displayName,
        PackageWorkPhase phase, long received, long expected, boolean cancellable, String error) implements CustomPacketPayload {
    public HostedMapProgressPayload {
        Objects.requireNonNull(epoch);
        Objects.requireNonNull(phase);
        if (revision < 0 || received < 0 || expected < -1 || expected >= 0 && received > expected
                || releaseId.length() > 128 || displayName.length() > 128 || error.length() > 256)
            throw new IllegalArgumentException("Invalid map progress");
    }

    public static final Type<HostedMapProgressPayload> TYPE = new Type<>(Veiled.id("hosted_map_progress"));
    public static final StreamCodec<RegistryFriendlyByteBuf, HostedMapProgressPayload> CODEC = StreamCodec.of((buf, progress) -> {
        buf.writeUUID(progress.epoch());
        buf.writeVarLong(progress.revision());
        buf.writeBoolean(progress.jobId() != null);
        if (progress.jobId() != null) buf.writeUUID(progress.jobId());
        buf.writeUtf(progress.releaseId(), 128);
        buf.writeUtf(progress.displayName(), 128);
        buf.writeEnum(progress.phase());
        buf.writeLong(progress.received());
        buf.writeLong(progress.expected());
        buf.writeBoolean(progress.cancellable());
        buf.writeUtf(progress.error(), 256);
    }, buf -> new HostedMapProgressPayload(buf.readUUID(), buf.readVarLong(), buf.readBoolean() ? buf.readUUID() : null,
        buf.readUtf(128), buf.readUtf(128), buf.readEnum(PackageWorkPhase.class), buf.readLong(), buf.readLong(), buf.readBoolean(), buf.readUtf(256)));

    @Override public Type<HostedMapProgressPayload> type() { return TYPE; }

    public record Cancel(UUID epoch, UUID jobId) implements CustomPacketPayload {
        public Cancel {
            Objects.requireNonNull(epoch);
            Objects.requireNonNull(jobId);
        }

        public static final Type<Cancel> TYPE = new Type<>(Veiled.id("cancel_hosted_map"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Cancel> CODEC = StreamCodec.of((buf, request) -> {
            buf.writeUUID(request.epoch());
            buf.writeUUID(request.jobId());
        }, buf -> new Cancel(buf.readUUID(), buf.readUUID()));

        @Override public Type<Cancel> type() { return TYPE; }
    }
}
