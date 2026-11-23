package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.UUID;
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

    static void writePage(RegistryFriendlyByteBuf output, UUID match, long sequence, String hash, long page) {
        write(output, match, sequence, hash);
        output.writeVarLong(page);
    }
}
