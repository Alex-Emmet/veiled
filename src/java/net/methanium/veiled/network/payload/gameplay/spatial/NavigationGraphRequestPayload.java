package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record NavigationGraphRequestPayload(UUID matchId, long contextSequence, String hash, NavigationTransferAddress address)
        implements CustomPacketPayload {
    public NavigationGraphRequestPayload(UUID id, String hash) { this(id, 0, hash); }
    public NavigationGraphRequestPayload(UUID id, long sequence, String hash) { this(id, sequence, hash, -1); }
    public NavigationGraphRequestPayload(UUID id, long sequence, String hash, long page) {
        this(id, sequence, hash, new NavigationTransferAddress(page));
    }

    public NavigationGraphRequestPayload {
        if (contextSequence < 0 || !hash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid spatial graph request");
        java.util.Objects.requireNonNull(address);
    }

    public long page() { return address.value(); }

    public static final Type<NavigationGraphRequestPayload> TYPE = new Type<>(Veiled.id("spatial_navigation_request_v7"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationGraphRequestPayload> CODEC = StreamCodec.of(
        (buf, value) -> NavigationWireSource.writePage(buf, value.matchId(), value.contextSequence(), value.hash(), value.address()),
        buf -> {
            var source = NavigationWireSource.read(buf);
            return new NavigationGraphRequestPayload(source.match(), source.sequence(), source.hash(), NavigationWireSource.readPage(buf));
        });

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
