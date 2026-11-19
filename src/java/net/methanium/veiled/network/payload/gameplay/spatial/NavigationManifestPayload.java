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

public record NavigationManifestPayload(UUID matchId, long contextSequence, String dimension, long revision, String hash, int length, int fragments)
        implements CustomPacketPayload {
    public NavigationManifestPayload(UUID id, String dimension, long revision, String hash, int length, int fragments) {
        this(id, 0, dimension, revision, hash, length, fragments);
    }
    public NavigationManifestPayload {
        if (contextSequence < 0 || !hash.matches("[0-9a-f]{64}") || length < 1 || length > net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactCodec.MAX_BYTES
                || fragments != (length + 16383) / 16384 || revision < 0) throw new IllegalArgumentException("Invalid navigation manifest");
    }
    public static final Type<NavigationManifestPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("spatial_navigation_manifest_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationManifestPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeVarLong(value.contextSequence()); buf.writeUtf(value.dimension(), 256); buf.writeLong(value.revision());
            buf.writeUtf(value.hash(), 64); buf.writeVarInt(value.length()); buf.writeVarInt(value.fragments()); },
        buf -> new NavigationManifestPayload(buf.readUUID(), buf.readVarLong(), buf.readUtf(256), buf.readLong(), buf.readUtf(64), buf.readVarInt(), buf.readVarInt()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
