package net.methanium.veiled.network.payload.inventory;

import io.netty.buffer.ByteBuf;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

public record InventoryMenuKey(
        UUID matchId,
        UUID openingRequestId,
        int containerId) {
    public static final StreamCodec<ByteBuf, InventoryMenuKey> STREAM_CODEC = StreamCodec.composite(
        UUIDUtil.STREAM_CODEC, InventoryMenuKey::matchId,
        UUIDUtil.STREAM_CODEC, InventoryMenuKey::openingRequestId,
        ByteBufCodecs.VAR_INT, InventoryMenuKey::containerId,
        InventoryMenuKey::new);

    public InventoryMenuKey {
        Objects.requireNonNull(matchId);
        Objects.requireNonNull(openingRequestId);
        if (containerId < 0) {
            throw new IllegalArgumentException("Invalid inventory menu ID");
        }
    }
}
