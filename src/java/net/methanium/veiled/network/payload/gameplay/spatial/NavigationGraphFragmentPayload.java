package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationFragmentLayout;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactCodec;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record NavigationGraphFragmentPayload(UUID matchId, long contextSequence, String hash, NavigationTransferAddress address,
        int length, int index, byte[] bytes) implements CustomPacketPayload {
    private static final int FRAGMENT_BYTES = NavigationTransferData.FRAGMENT_BYTES;

    public NavigationGraphFragmentPayload(UUID id, String hash, int index, byte[] bytes) {
        this(id, 0, hash, index, bytes);
    }

    public NavigationGraphFragmentPayload(UUID id, long sequence, String hash, int index, byte[] bytes) {
        this(id, sequence, hash, -1, 0, index, bytes);
    }

    public NavigationGraphFragmentPayload(UUID id, long sequence, String hash, long page, int length, int index, byte[] bytes) {
        this(id, sequence, hash, new NavigationTransferAddress(page), length, index, bytes);
    }

    public NavigationGraphFragmentPayload {
        if (contextSequence < 0 || index < 0 || bytes.length < 1 || bytes.length > FRAGMENT_BYTES || !hash.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Invalid navigation fragment");
        if (address.value() == -1 && address.preloadPage() < 0) {
            if (length != 0 || index >= NavigationFragmentLayout.count(NavigationArtifactCodec.MAX_BYTES, FRAGMENT_BYTES))
                throw new IllegalArgumentException("Invalid legacy navigation fragment bounds");
        } else {
            int maximum = address.preloadPage() >= 0 ? NavigationTransferData.PRELOAD_PAGE_BYTES
                : address.road() != null ? PagedNavigationFile.MAX_ROAD_TRANSFER_BYTES
                : address.physical() != null ? PagedNavigationFile.MAX_SHARDED_TRANSFER_BYTES
                : address.value() >= 0 ? PagedNavigationFile.MAX_TRANSFER_BYTES : PagedNavigationFile.MAX_PATH_TRANSFER_BYTES;
            if (length > maximum || bytes.length != NavigationFragmentLayout.length(length, FRAGMENT_BYTES, index))
                throw new IllegalArgumentException("Invalid navigation page fragment bounds");
        }
        bytes = bytes.clone();
    }

    @Override public byte[] bytes() { return bytes.clone(); }
    public long page() { return address.value(); }

    public static final Type<NavigationGraphFragmentPayload> TYPE = new Type<>(Veiled.id("spatial_navigation_fragment_v8"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationGraphFragmentPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            NavigationWireSource.writePage(buf, value.matchId(), value.contextSequence(), value.hash(), value.address());
            buf.writeVarInt(value.length());
            buf.writeVarInt(value.index());
            buf.writeByteArray(value.bytes);
        },
        buf -> {
            var source = NavigationWireSource.read(buf);
            return new NavigationGraphFragmentPayload(source.match(), source.sequence(), source.hash(), NavigationWireSource.readPage(buf),
                buf.readVarInt(), buf.readVarInt(), buf.readByteArray(FRAGMENT_BYTES));
        });
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
