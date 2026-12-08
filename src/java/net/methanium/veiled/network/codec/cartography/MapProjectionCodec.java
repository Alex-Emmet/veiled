package net.methanium.veiled.network.codec.cartography;

import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.minecraft.network.FriendlyByteBuf;

public final class MapProjectionCodec {
    private MapProjectionCodec() {}
    public static void write(FriendlyByteBuf buffer, MapProjection value) {
        CartographyValidator.requireValidProjection(value);
        buffer.writeDouble(value.originX()); buffer.writeDouble(value.originZ());
        buffer.writeDouble(value.offsetX()); buffer.writeDouble(value.offsetY());
        buffer.writeDouble(value.scaleX()); buffer.writeDouble(value.scaleY());
        buffer.writeDouble(value.shearX()); buffer.writeDouble(value.shearY());
    }
    public static MapProjection read(FriendlyByteBuf buffer) {
        var value = new MapProjection(buffer.readDouble(), buffer.readDouble(), buffer.readDouble(),
            buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
        CartographyValidator.requireValidProjection(value);
        return value;
    }
}
