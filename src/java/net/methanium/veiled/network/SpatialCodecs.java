package net.methanium.veiled.network;

import java.util.Optional;
import net.methanium.veiled.map.*;
import net.methanium.veiled.spatial.*;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class SpatialCodecs {
    private SpatialCodecs() {}
    public static void context(RegistryFriendlyByteBuf buf, SpatialContextUpdate update) {
        buf.writeVarLong(update.contextSequence()); buf.writeBoolean(update.context().isPresent());
        if (update.context().isEmpty()) return;
        var view = update.context().get();
        buf.writeUUID(view.id().value()); buf.writeEnum(view.kind()); buf.writeUtf(view.dimension(), 256);
        buf.writeUtf(view.mapId(), 80); buf.writeVarLong(view.metadataRevision()); buf.writeVarLong(view.artifactRevision());
    }
    public static SpatialContextUpdate context(RegistryFriendlyByteBuf buf) {
        long sequence = buf.readVarLong();
        return new SpatialContextUpdate(sequence, buf.readBoolean() ? Optional.of(new SpatialContextView(
            new SpatialContextId(buf.readUUID()), buf.readEnum(SpatialContextKind.class), buf.readUtf(256), buf.readUtf(80),
            buf.readVarLong(), buf.readVarLong())) : Optional.empty());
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
            buf.writeUtf(update.target().get().targetId(), 80); target(buf, update.target().get().destination());
        }
    }
    public static GuidanceUpdate guidance(RegistryFriendlyByteBuf buf) {
        var id = new SpatialContextId(buf.readUUID()); long sequence = buf.readVarLong(), revision = buf.readVarLong();
        return new GuidanceUpdate(id, sequence, revision, buf.readBoolean()
            ? Optional.of(new GuidanceTarget(id, buf.readUtf(80), revision, target(buf))) : Optional.empty());
    }
}
