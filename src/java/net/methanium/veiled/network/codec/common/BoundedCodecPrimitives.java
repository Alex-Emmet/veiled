package net.methanium.veiled.network.codec.common;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class BoundedCodecPrimitives {
    private BoundedCodecPrimitives() {}

    public static <T> void list(RegistryFriendlyByteBuf buffer, List<T> values, BiConsumer<RegistryFriendlyByteBuf, T> writer) {
        buffer.writeVarInt(values.size());
        values.forEach(value -> writer.accept(buffer, value));
    }

    public static <T> List<T> readList(RegistryFriendlyByteBuf buffer, Function<RegistryFriendlyByteBuf, T> reader, String prefix) {
        int count = buffer.readVarInt();
        if (count < 0 || count > 4096) throw new IllegalArgumentException(prefix + count);
        List<T> values = new ArrayList<>(count);
        for (int index = 0; index < count; index++) values.add(reader.apply(buffer));
        return List.copyOf(values);
    }

    public static <T> void optional(RegistryFriendlyByteBuf buffer, T value, BiConsumer<RegistryFriendlyByteBuf, T> writer) {
        buffer.writeBoolean(value != null);
        if (value != null) writer.accept(buffer, value);
    }

    public static <T> T optional(RegistryFriendlyByteBuf buffer, Function<RegistryFriendlyByteBuf, T> reader) {
        return buffer.readBoolean() ? reader.apply(buffer) : null;
    }

    public static void string(RegistryFriendlyByteBuf buffer, String value) { buffer.writeUtf(value); }
    public static String string(RegistryFriendlyByteBuf buffer) { return buffer.readUtf(); }
    public static void uuid(RegistryFriendlyByteBuf buffer, UUID value) { buffer.writeUUID(value); }
    public static UUID uuid(RegistryFriendlyByteBuf buffer) { return buffer.readUUID(); }
}
