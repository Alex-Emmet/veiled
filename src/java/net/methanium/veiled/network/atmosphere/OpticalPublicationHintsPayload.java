package net.methanium.veiled.network.atmosphere;

import io.netty.buffer.ByteBuf;
import net.methanium.veiled.Veiled;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record OpticalPublicationHintsPayload(OpticalCaptureHintsPayload hints, Product product) implements CustomPacketPayload {
    public static final Type<OpticalPublicationHintsPayload> TYPE = new Type<>(Veiled.id("optical_capture_hints_v3"));

    public record Product(String receiptDigest, String templateDigest, long revision) {
        private static final StreamCodec<ByteBuf, String> DIGEST = ByteBufCodecs.stringUtf8(64);
        private static final StreamCodec<ByteBuf, Product> CODEC = StreamCodec.composite(
            DIGEST, Product::receiptDigest,
            DIGEST, Product::templateDigest,
            ByteBufCodecs.VAR_LONG, Product::revision,
            Product::new);

        public boolean valid() {
            return receiptDigest != null && receiptDigest.matches("[0-9a-f]{64}")
                && templateDigest != null && templateDigest.matches("[0-9a-f]{64}") && revision > 0;
        }
    }

    public static final StreamCodec<ByteBuf, OpticalPublicationHintsPayload> CODEC = StreamCodec.composite(
        OpticalCaptureHintsPayload.CODEC, OpticalPublicationHintsPayload::hints,
        Product.CODEC, OpticalPublicationHintsPayload::product,
        OpticalPublicationHintsPayload::new);

    @Override public Type<OpticalPublicationHintsPayload> type() { return TYPE; }
}
