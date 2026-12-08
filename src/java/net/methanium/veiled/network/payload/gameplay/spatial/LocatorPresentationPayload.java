package net.methanium.veiled.network.payload.gameplay.spatial;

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
