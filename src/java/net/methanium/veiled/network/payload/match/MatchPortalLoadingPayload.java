package net.methanium.veiled.network.payload.match;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.gameplay.PortalProjectionWire;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record MatchPortalLoadingPayload(MatchClientLoadingPayload loading, UUID request, PortalProjectionHeader header,
        List<Address> required) implements CustomPacketPayload {
    public static final Type<MatchPortalLoadingPayload> TYPE = new Type<>(Veiled.id("match_portal_loading_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MatchPortalLoadingPayload> CODEC = StreamCodec.of((out, value) -> {
        MatchClientLoadingPayload.CODEC.encode(out, value.loading());
        out.writeUUID(value.request());
        PortalProjectionWire.writeHeader(out, value.header());
        out.writeVarInt(value.required().size());
        for (var address : value.required()) PortalProjectionWire.writeAddress(out, address);
    }, in -> {
        var loading = MatchClientLoadingPayload.CODEC.decode(in);
        UUID request = in.readUUID();
        var header = PortalProjectionWire.readHeader(in);
        int count = in.readVarInt();
        if (count < 0 || count > PortalProjectionHeader.MAX_WINDOW_PAGES)
            throw new IllegalArgumentException("Invalid required portal coverage length");
        var required = new ArrayList<Address>(count);
        for (int index = 0; index < count; index++) required.add(PortalProjectionWire.readAddress(in));
        return new MatchPortalLoadingPayload(loading, request, header, required);
    });

    public MatchPortalLoadingPayload {
        Objects.requireNonNull(loading);
        Objects.requireNonNull(request);
        Objects.requireNonNull(header);
        required = List.copyOf(required);
        var key = header.key();
        if (!key.matchId().equals(loading.matchId()) || !key.contextId().value().equals(loading.contextId())
                || key.contextSequence() != loading.contextSequence()
                || !header.dimension().equals(Identifier.parse(loading.dimension()))
                || required.size() > PortalProjectionHeader.MAX_WINDOW_PAGES || new HashSet<>(required).size() != required.size()
                || required.stream().anyMatch(address -> !header.coverage().contains(address)))
            throw new IllegalArgumentException("Portal loading does not match its destination");
    }

    @Override public Type<MatchPortalLoadingPayload> type() { return TYPE; }
}
