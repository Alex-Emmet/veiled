package net.methanium.veiled.network.recap;

import java.util.Objects;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RequestRecapPagePayload(RecapArchiveWire.Address address) implements CustomPacketPayload {
    public static final Type<RequestRecapPagePayload> TYPE = new Type<>(Veiled.id("request_recap_page_v2"));

    public RequestRecapPagePayload {
        Objects.requireNonNull(address);
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, RequestRecapPagePayload> CODEC = StreamCodec.of(
        (buf, value) -> value.address.write(buf), buf -> new RequestRecapPagePayload(RecapArchiveWire.Address.read(buf)));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
