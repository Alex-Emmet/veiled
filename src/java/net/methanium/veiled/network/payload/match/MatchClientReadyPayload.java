package net.methanium.veiled.network.payload.match;

import java.util.UUID;
import net.methanium.veiled.network.codec.gameplay.PortalProjectionWire;
import net.methanium.veiled.spatial.portal.PortalProjectionKey;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record MatchClientReadyPayload(UUID matchId, long token, PortalUsability portalUsability) implements CustomPacketPayload {
    public record PortalUsability(UUID request, PortalProjectionKey projection) {}

    public static final Type<MatchClientReadyPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("match_client_ready_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MatchClientReadyPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeUUID(value.matchId());
            buf.writeLong(value.token());
            var portal = value.portalUsability();
            buf.writeBoolean(portal != null);
            if (portal != null) {
                buf.writeUUID(portal.request());
                PortalProjectionWire.writeKey(buf, portal.projection());
            }
        }, buf -> new MatchClientReadyPayload(buf.readUUID(), buf.readLong(),
            buf.readBoolean() ? new PortalUsability(buf.readUUID(), PortalProjectionWire.readKey(buf)) : null));

    public MatchClientReadyPayload {
        if (portalUsability != null && !matchId.equals(portalUsability.projection().matchId()))
            throw new IllegalArgumentException("Portal readiness belongs to another match");
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
