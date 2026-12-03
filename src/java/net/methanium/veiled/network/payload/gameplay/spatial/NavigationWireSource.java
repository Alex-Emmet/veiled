package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.ArrayList;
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
        output.writeByte(!page.physicalPages().isEmpty() ? 4 : page.preloadPage() >= 0 ? 3 : page.road() != null ? 2 : physical != null ? 1 : 0);
        if (page.preloadPage() >= 0) output.writeVarLong(page.preloadPage());
        if (page.road() != null) output.writeByteArray(RoadAssetKeyCodec.encode(page.road()));
        if (!page.physicalPages().isEmpty()) {
            output.writeVarInt(page.physicalPages().size());
            for (var key : page.physicalPages()) {
                output.writeVarLong(key.coordinate().value());
                writePhysical(output, key);
            }
        } else if (physical != null) {
            writePhysical(output, physical);
        }
        output.writeVarLong(page.attempt());
    }

    private static void writePhysical(RegistryFriendlyByteBuf output, ShardedNavigationPage.Key physical) {
        output.writeVarLong(physical.shard());
        output.writeVarInt(physical.localNode());
        output.writeByte(physical.kind().code());
        output.writeVarLong(physical.firstOrdinal());
    }

    static NavigationTransferAddress readPage(RegistryFriendlyByteBuf input) {
        long value = input.readVarLong();
        var address = switch (input.readUnsignedByte()) {
            case 0 -> new NavigationTransferAddress(value);
            case 1 -> new NavigationTransferAddress(new ShardedNavigationPage.Key(new NavigationPageId(value), input.readVarLong(),
                input.readVarInt(), ShardedNavigationPage.Kind.fromCode(input.readUnsignedByte()), input.readVarLong()));
            case 2 -> new NavigationTransferAddress(value, null, RoadAssetKeyCodec.decode(input.readByteArray(RoadAssetKeyCodec.BYTES)));
            case 4 -> {
                int count = input.readVarInt();
                if (count < 1 || count > NavigationTransferAddress.MAX_PHYSICAL_PAGES)
                    throw new IllegalArgumentException("Invalid physical page request count");
                var keys = new ArrayList<ShardedNavigationPage.Key>(count);
                for (int i = 0; i < count; i++) keys.add(new ShardedNavigationPage.Key(
                    new NavigationPageId(input.readVarLong()), input.readVarLong(), input.readVarInt(),
                    ShardedNavigationPage.Kind.fromCode(input.readUnsignedByte()), input.readVarLong()));
                var batch = new NavigationTransferAddress(keys);
                if (batch.value() != value) throw new IllegalArgumentException("Invalid physical batch primary");
                yield batch;
            }
            case 3 -> {
                if (value != -1) throw new IllegalArgumentException("Invalid navigation preload address");
                yield NavigationTransferAddress.preload(input.readVarLong());
            }
            default -> throw new IllegalArgumentException("Unknown navigation address namespace");
        };
        return address.withAttempt(input.readVarLong());
    }
}
