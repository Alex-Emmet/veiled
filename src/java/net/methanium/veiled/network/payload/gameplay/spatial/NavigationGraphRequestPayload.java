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
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record NavigationGraphRequestPayload(UUID matchId, long contextSequence, String hash) implements CustomPacketPayload {
    public NavigationGraphRequestPayload(UUID id, String hash) { this(id, 0, hash); }
    public NavigationGraphRequestPayload {
        if (contextSequence < 0 || !hash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid spatial graph request");
    }
    public static final Type<NavigationGraphRequestPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("spatial_navigation_request_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationGraphRequestPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeVarLong(value.contextSequence()); buf.writeUtf(value.hash(), 64); },
        buf -> new NavigationGraphRequestPayload(buf.readUUID(), buf.readVarLong(), buf.readUtf(64)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
