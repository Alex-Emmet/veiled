package net.methanium.veiled.network.codec.cartography;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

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
