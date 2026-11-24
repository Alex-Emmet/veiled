package net.methanium.veiled.network.payload.spatial;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record BoundaryPagePayload(BoundaryManifestPayload manifest, int index, byte[] bytes) implements CustomPacketPayload {
    public static final Type<BoundaryPagePayload> TYPE = new Type<>(Veiled.id("spatial_boundary_page_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, BoundaryPagePayload> CODEC = StreamCodec.of(
        (out, page) -> {
            page.manifest.write(out);
            out.writeVarInt(page.index);
            out.writeBytes(page.bytes);
        }, in -> {
            var manifest = BoundaryManifestPayload.read(in);
            int index = in.readVarInt();
            byte[] bytes = new byte[manifest.pageLength(index)];
            in.readBytes(bytes);
            return new BoundaryPagePayload(manifest, index, bytes);
        });

    public BoundaryPagePayload {
        if (bytes.length != manifest.pageLength(index)) throw new IllegalArgumentException("Invalid boundary page length");
        bytes = bytes.clone();
    }

    @Override
    public byte[] bytes() { return bytes.clone(); }

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
