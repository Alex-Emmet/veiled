package net.methanium.veiled.network.payload.gameplay.spatial;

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
import net.methanium.veiled.config.model.LocatorBarMode;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record LocatorPresentationPayload(UUID matchId, LocatorBarMode mode, double mapDiameter)
        implements CustomPacketPayload {
    public static final Type<LocatorPresentationPayload> TYPE = new Type<>(Veiled.id("locator_presentation"));
    public static final StreamCodec<RegistryFriendlyByteBuf, LocatorPresentationPayload> CODEC = StreamCodec.of(
        (buffer, value) -> {
            buffer.writeUUID(value.matchId());
            buffer.writeEnum(value.mode());
            buffer.writeDouble(value.mapDiameter());
        }, buffer -> new LocatorPresentationPayload(buffer.readUUID(), buffer.readEnum(LocatorBarMode.class), buffer.readDouble()));

    public LocatorPresentationPayload {
        java.util.Objects.requireNonNull(matchId);
        java.util.Objects.requireNonNull(mode);
        if (!Double.isFinite(mapDiameter) || mapDiameter <= 0) throw new IllegalArgumentException("Invalid map diameter");
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
