package net.methanium.veiled.network.payload.setup;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.hosting.catalogue.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SelectHostedMapPayload(UUID roomEpoch, UUID operationId, long expectedSelectionRevision,
        long expectedConfigRevision, String releaseId, InstalledMapSelection selection, boolean clearOverrides) implements CustomPacketPayload {
    public SelectHostedMapPayload {
        java.util.Objects.requireNonNull(roomEpoch); java.util.Objects.requireNonNull(operationId);
        java.util.Objects.requireNonNull(selection); PackagePaths.requireId(releaseId);
        if (expectedSelectionRevision < 0 || expectedConfigRevision < 0) throw new IllegalArgumentException("Negative selection revision");
    }
    public static final Type<SelectHostedMapPayload> TYPE = new Type<>(Veiled.id("select_hosted_map"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SelectHostedMapPayload> CODEC = StreamCodec.of((b, p) -> {
        b.writeUUID(p.roomEpoch()); b.writeUUID(p.operationId()); b.writeVarLong(p.expectedSelectionRevision()); b.writeVarLong(p.expectedConfigRevision());
        b.writeUtf(p.releaseId(), 128); b.writeUtf(p.selection().archiveSha256(), 64); b.writeUtf(p.selection().mapId(), 128);
        b.writeVarLong(p.selection().metadataRevision()); b.writeUtf(p.selection().worldTemplateId(), 128);
        b.writeVarLong(p.selection().artifactRevision()); b.writeBoolean(p.clearOverrides());
    }, b -> new SelectHostedMapPayload(b.readUUID(), b.readUUID(), b.readVarLong(), b.readVarLong(), b.readUtf(128),
        new InstalledMapSelection(b.readUtf(64), b.readUtf(128), b.readVarLong(), b.readUtf(128), b.readVarLong()), b.readBoolean()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    public record Result(SetupApplyResultPayload result) implements CustomPacketPayload {
        public static final Type<Result> TYPE = new Type<>(Veiled.id("select_hosted_map_result"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Result> CODEC = StreamCodec.of(
            (b, p) -> SetupApplyResultPayload.CODEC.encode(b, p.result()), b -> new Result(SetupApplyResultPayload.CODEC.decode(b)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
