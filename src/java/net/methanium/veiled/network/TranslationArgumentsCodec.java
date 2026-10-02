package net.methanium.veiled.network;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;

final class TranslationArgumentsCodec {
    private TranslationArgumentsCodec() {}

    static void write(RegistryFriendlyByteBuf buffer, List<String> values) {
        if (values.size() > 64) throw new IllegalArgumentException("Too many translation arguments");
        buffer.writeVarInt(values.size());
        for (String value : values) buffer.writeUtf(value);
    }

    static List<String> read(RegistryFriendlyByteBuf buffer) {
        int size = buffer.readVarInt();
        if (size < 0 || size > 64) throw new IllegalArgumentException("Invalid translation argument count: " + size);
        List<String> values = new ArrayList<>(size);
        for (int i = 0; i < size; i++) values.add(buffer.readUtf());
        return List.copyOf(values);
    }
}
