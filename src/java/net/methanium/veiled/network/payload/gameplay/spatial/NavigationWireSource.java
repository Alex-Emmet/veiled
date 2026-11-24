package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKeyCodec;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.minecraft.network.RegistryFriendlyByteBuf;

record NavigationWireSource(UUID match, long sequence, String hash) {
    static void write(RegistryFriendlyByteBuf output, UUID match, long sequence, String hash) {
        output.writeUUID(match);
        output.writeVarLong(sequence);
        output.writeUtf(hash, 64);
    }

    static NavigationWireSource read(RegistryFriendlyByteBuf input) {
        return new NavigationWireSource(input.readUUID(), input.readVarLong(), input.readUtf(64));
    }

    static void writePage(RegistryFriendlyByteBuf output, UUID match, long sequence, String hash, NavigationTransferAddress page) {
        write(output, match, sequence, hash);
        output.writeVarLong(page.value());
        var physical = page.physical();
        output.writeByte(page.road() != null ? 2 : physical != null ? 1 : 0);
        if (page.road() != null) output.writeByteArray(RoadAssetKeyCodec.encode(page.road()));
        if (physical != null) {
            output.writeVarLong(physical.shard());
            output.writeVarInt(physical.localNode());
            output.writeByte(physical.kind().code());
            output.writeVarLong(physical.firstOrdinal());
        }
    }

    static NavigationTransferAddress readPage(RegistryFriendlyByteBuf input) {
        long value = input.readVarLong();
        return switch (input.readUnsignedByte()) {
            case 0 -> new NavigationTransferAddress(value);
            case 1 -> new NavigationTransferAddress(new ShardedNavigationPage.Key(new NavigationPageId(value), input.readVarLong(),
                input.readVarInt(), ShardedNavigationPage.Kind.fromCode(input.readUnsignedByte()), input.readVarLong()));
            case 2 -> new NavigationTransferAddress(value, null, RoadAssetKeyCodec.decode(input.readByteArray(RoadAssetKeyCodec.BYTES)));
            default -> throw new IllegalArgumentException("Unknown navigation address namespace");
        };
    }
}
