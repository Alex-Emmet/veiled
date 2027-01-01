package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.spatial.navigation.NavigationFragmentLayout;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Tells one player which direction table their map uses.
 *
 * @param hash the SHA-256 of the direction table
 * @param length the size of the direction table
 * @param preloads the direction maps this player will need, most urgent first; never names another player's house
 */
public record NavigationManifestPayload(UUID context, long sequence, String dimension, long revision, String hash, int length,
        List<Integer> preloads) implements CustomPacketPayload {
    public NavigationManifestPayload {
        preloads = List.copyOf(preloads);
        if (sequence < 0 || revision < 0 || !hash.matches("[0-9a-f]{64}") || length < 1 || length > NavigationFragmentLayout.MAX_TABLE_BYTES
                || preloads.size() > NavigationFragmentLayout.MAX_DESTINATIONS || preloads.stream().anyMatch(map -> map < 0))
            throw new IllegalArgumentException("Invalid navigation manifest");
    }

    public static final Type<NavigationManifestPayload> TYPE = new Type<>(Veiled.id("navigation_manifest"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationManifestPayload> CODEC = StreamCodec.of(
        (output, value) -> {
            output.writeUUID(value.context());
            output.writeVarLong(value.sequence());
            output.writeUtf(value.dimension(), 256);
            output.writeLong(value.revision());
            output.writeUtf(value.hash(), 64);
            output.writeVarInt(value.length());
            output.writeVarInt(value.preloads().size());
            for (int map : value.preloads()) output.writeVarInt(map);
        }, input -> new NavigationManifestPayload(input.readUUID(), input.readVarLong(), input.readUtf(256), input.readLong(),
            input.readUtf(64), input.readVarInt(), preloads(input)));

    private static List<Integer> preloads(RegistryFriendlyByteBuf input) {
        int count = input.readVarInt();
        if (count < 0 || count > NavigationFragmentLayout.MAX_DESTINATIONS) throw new IllegalArgumentException("Invalid navigation manifest");
        var maps = new ArrayList<Integer>(count);
        for (int index = 0; index < count; index++) maps.add(input.readVarInt());
        return maps;
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
