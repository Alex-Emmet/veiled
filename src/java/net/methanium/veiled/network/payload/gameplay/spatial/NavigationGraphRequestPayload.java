package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetAddress;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record NavigationGraphRequestPayload(UUID matchId, long contextSequence, String hash, long page) implements CustomPacketPayload {
    public NavigationGraphRequestPayload(UUID id, String hash) { this(id, 0, hash); }
    public NavigationGraphRequestPayload(UUID id, long sequence, String hash) { this(id, sequence, hash, -1); }

    public NavigationGraphRequestPayload {
        if (contextSequence < 0 || !hash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid spatial graph request");
        if (page >= 0) new NavigationPageId(page);
        else if (page < -1) PathAssetAddress.decode(page);
    }

    public static final Type<NavigationGraphRequestPayload> TYPE = new Type<>(Veiled.id("spatial_navigation_request_v3"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationGraphRequestPayload> CODEC = StreamCodec.of(
        (buf, value) -> NavigationWireSource.writePage(buf, value.matchId(), value.contextSequence(), value.hash(), value.page()),
        buf -> {
            var source = NavigationWireSource.read(buf);
            return new NavigationGraphRequestPayload(source.match(), source.sequence(), source.hash(), buf.readVarLong());
        });

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
