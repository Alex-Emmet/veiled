package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

/**
 * One download of one piece.
 *
 * @param hash the hash of the direction table that numbers the pieces
 * @param piece the position in that table, or {@link #TABLE} for the table itself
 * @param attempt tells an answer to an earlier, abandoned request apart
 */
public record NavigationPieceAddress(UUID context, long sequence, String hash, int piece, int attempt) {
    public static final int TABLE = -1;

    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationPieceAddress> CODEC = StreamCodec.of(
        (output, value) -> {
            output.writeUUID(value.context());
            output.writeVarLong(value.sequence());
            output.writeUtf(value.hash(), 64);
            output.writeVarInt(value.piece() + 1);
            output.writeVarInt(value.attempt());
        }, input -> new NavigationPieceAddress(input.readUUID(), input.readVarLong(), input.readUtf(64), input.readVarInt() - 1, input.readVarInt()));

    public NavigationPieceAddress {
        if (sequence < 0 || !hash.matches("[0-9a-f]{64}") || piece < TABLE || attempt < 0)
            throw new IllegalArgumentException("Invalid navigation piece address");
    }
}
