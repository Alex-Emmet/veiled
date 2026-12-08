package net.methanium.veiled.network.codec.common;

import java.util.ArrayList;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.map.spatial.TriggerVolume;
import net.methanium.veiled.network.codec.cartography.MapElementCodec;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class SpatialMetadataCodec {
    private SpatialMetadataCodec() {}
    public static void location(RegistryFriendlyByteBuf buf, NamedLocation value) {
        buf.writeUtf(value.id(), SpatialMetadata.MAX_ID_LENGTH);
        buf.writeUtf(value.labelKey(), NamedLocation.MAX_LABEL_LENGTH);
        SpatialCodecs.target(buf, value.target().target());
        buf.writeBoolean(value.target().objectId() != null);
        if (value.target().objectId() != null) buf.writeUUID(value.target().objectId());
    }
    public static NamedLocation location(RegistryFriendlyByteBuf buf) {
        String id = buf.readUtf(SpatialMetadata.MAX_ID_LENGTH);
        String labelKey = buf.readUtf(NamedLocation.MAX_LABEL_LENGTH);
        var target = SpatialCodecs.target(buf);
        return new NamedLocation(id, labelKey, new PositionRegion(target, buf.readBoolean() ? buf.readUUID() : null));
    }
    public static void volume(RegistryFriendlyByteBuf buf, TriggerVolume value) {
        buf.writeUtf(value.id(), SpatialMetadata.MAX_ID_LENGTH); buf.writeDouble(value.minX()); buf.writeDouble(value.minY()); buf.writeDouble(value.minZ());
        buf.writeDouble(value.maxX()); buf.writeDouble(value.maxY()); buf.writeDouble(value.maxZ());
    }
    public static TriggerVolume volume(RegistryFriendlyByteBuf buf) {
        return new TriggerVolume(buf.readUtf(SpatialMetadata.MAX_ID_LENGTH), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble());
    }
    public static void write(RegistryFriendlyByteBuf buf, SpatialMetadata value) {
        buf.writeVarInt(value.locations().size()); for (var location : value.locations()) location(buf, location);
        buf.writeVarInt(value.triggerVolumes().size()); for (var volume : value.triggerVolumes()) volume(buf, volume);
    }
    public static SpatialMetadata read(RegistryFriendlyByteBuf buf) {
        var locations = new ArrayList<NamedLocation>();
        for (int count = MapElementCodec.count(buf, SpatialMetadata.MAX_ENTRIES); count > 0; count--) locations.add(location(buf));
        var volumes = new ArrayList<TriggerVolume>();
        for (int count = MapElementCodec.count(buf, SpatialMetadata.MAX_ENTRIES); count > 0; count--) volumes.add(volume(buf));
        return new SpatialMetadata(locations, volumes);
    }
}
