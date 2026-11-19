package net.methanium.veiled.network.payload.setup.map;

import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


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
