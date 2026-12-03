package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAssetException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record NavigationReadFailurePayload(UUID matchId, long contextSequence, String hash, NavigationTransferAddress address,
        NavigationAssetException.Kind kind) implements CustomPacketPayload {
    public NavigationReadFailurePayload {
        if (contextSequence < 0 || !hash.matches("[0-9a-f]{64}") || address.value() == -1 && address.preloadPage() < 0)
            throw new IllegalArgumentException("Invalid navigation read failure");
        Objects.requireNonNull(kind);
    }

    public static final Type<NavigationReadFailurePayload> TYPE = new Type<>(Veiled.id("spatial_navigation_read_failure"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationReadFailurePayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            NavigationWireSource.writePage(buf, value.matchId(), value.contextSequence(), value.hash(), value.address());
            buf.writeEnum(value.kind());
        },
        buf -> {
            var source = NavigationWireSource.read(buf);
            return new NavigationReadFailurePayload(source.match(), source.sequence(), source.hash(), NavigationWireSource.readPage(buf),
                buf.readEnum(NavigationAssetException.Kind.class));
        });

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
