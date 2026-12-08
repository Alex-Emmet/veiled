package net.methanium.veiled.network.codec.common;

import java.util.Optional;
import net.methanium.veiled.map.model.MapIds;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.methanium.veiled.spatial.GuidanceUpdate;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.methanium.veiled.spatial.SpatialContextUpdate;
import net.methanium.veiled.spatial.SpatialContextView;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class SpatialCodecs {
    private SpatialCodecs() {}
    public static void context(RegistryFriendlyByteBuf buf, SpatialContextUpdate update) {
        buf.writeVarLong(update.contextSequence()); buf.writeBoolean(update.context().isPresent());
        if (update.context().isEmpty()) return;
        var view = update.context().get();
        buf.writeUUID(view.id().value());
        buf.writeByte(switch (view.kind()) {
            case PUBLIC_LOBBY -> 0;
            case MATCH -> 1;
            case EDITOR -> 2;
            case PREVIEW -> 3;
            case LOBBY_RECOVERY -> 4;
        });
        buf.writeUtf(view.dimension(), 256);
        buf.writeUtf(view.mapId(), MapIds.MAX_LENGTH); buf.writeVarLong(view.metadataRevision()); buf.writeVarLong(view.artifactRevision());
        if (view.navigationRevision() != view.artifactRevision()) buf.writeVarLong(view.navigationRevision());
    }
    public static SpatialContextUpdate context(RegistryFriendlyByteBuf buf) {
        long sequence = buf.readVarLong();
        if (!buf.readBoolean()) return new SpatialContextUpdate(sequence, Optional.empty());
        var id = new SpatialContextId(buf.readUUID());
        var kind = contextKind(buf);
        String dimension = buf.readUtf(256);
        String map = buf.readUtf(MapIds.MAX_LENGTH);
        long metadataRevision = buf.readVarLong();
        long artifactRevision = buf.readVarLong();
        long navigationRevision = buf.isReadable() ? buf.readVarLong() : artifactRevision;
        return new SpatialContextUpdate(sequence, Optional.of(new SpatialContextView(id, kind, dimension, map,
            metadataRevision, artifactRevision, navigationRevision)));
    }

    private static SpatialContextKind contextKind(RegistryFriendlyByteBuf buf) {
        return switch (buf.readUnsignedByte()) {
            case 0 -> SpatialContextKind.PUBLIC_LOBBY;
            case 1 -> SpatialContextKind.MATCH;
            case 2 -> SpatialContextKind.EDITOR;
            case 3 -> SpatialContextKind.PREVIEW;
            case 4 -> SpatialContextKind.LOBBY_RECOVERY;
            default -> throw new io.netty.handler.codec.DecoderException("Unknown spatial context kind");
        };
    }
    public static void target(RegistryFriendlyByteBuf buf, PositionTarget target) {
        var anchor = target.anchor();
        buf.writeDouble(anchor.x()); buf.writeDouble(anchor.y()); buf.writeDouble(anchor.z());
        buf.writeFloat(anchor.yaw()); buf.writeFloat(anchor.pitch());
        buf.writeDouble(target.horizontalRadius()); buf.writeDouble(target.verticalTolerance());
    }
    public static PositionTarget target(RegistryFriendlyByteBuf buf) {
        return new PositionTarget(new PositionAnchor(buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readFloat(), buf.readFloat()),
            buf.readDouble(), buf.readDouble());
    }
    public static void guidance(RegistryFriendlyByteBuf buf, GuidanceUpdate update) {
        buf.writeUUID(update.contextId().value()); buf.writeVarLong(update.contextSequence()); buf.writeVarLong(update.targetRevision());
        buf.writeBoolean(update.target().isPresent());
        if (update.target().isPresent()) {
            var guidance = update.target().orElseThrow();
            buf.writeUtf(guidance.targetId(), 80);
            target(buf, guidance.destination());
            buf.writeBoolean(guidance.localOnly());
            buf.writeBoolean(guidance.objectId() != null);
            if (guidance.objectId() != null) buf.writeUUID(guidance.objectId());
        }
    }
    public static GuidanceUpdate guidance(RegistryFriendlyByteBuf buf) {
        var id = new SpatialContextId(buf.readUUID());
        long sequence = buf.readVarLong(), revision = buf.readVarLong();
        if (!buf.readBoolean()) return new GuidanceUpdate(id, sequence, revision, Optional.empty());

        var targetId = buf.readUtf(80);
        var destination = target(buf);
        boolean localOnly = buf.readBoolean();
        var objectId = buf.readBoolean() ? buf.readUUID() : null;
        return new GuidanceUpdate(id, sequence, revision, Optional.of(new GuidanceTarget(id, targetId, revision, destination,
            localOnly, objectId)));
    }
}
