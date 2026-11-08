package net.methanium.veiled.network;

import java.util.ArrayList;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.map.spatial.*;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class SpatialMetadataCodec {
    private SpatialMetadataCodec() {}
    public static void location(RegistryFriendlyByteBuf buf, NamedLocation value) {
        buf.writeUtf(value.id(), 80); buf.writeUtf(value.labelKey(), 256); SpatialCodecs.target(buf, value.target().target());
    }
    public static NamedLocation location(RegistryFriendlyByteBuf buf) {
        return new NamedLocation(buf.readUtf(80), buf.readUtf(256), new PositionRegion(SpatialCodecs.target(buf)));
    }
    public static void volume(RegistryFriendlyByteBuf buf, TriggerVolume value) {
        buf.writeUtf(value.id(), 80); buf.writeDouble(value.minX()); buf.writeDouble(value.minY()); buf.writeDouble(value.minZ());
        buf.writeDouble(value.maxX()); buf.writeDouble(value.maxY()); buf.writeDouble(value.maxZ());
    }
    public static TriggerVolume volume(RegistryFriendlyByteBuf buf) {
        return new TriggerVolume(buf.readUtf(80), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble());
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
