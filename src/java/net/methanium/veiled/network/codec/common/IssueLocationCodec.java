package net.methanium.veiled.network.codec.common;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.methanium.veiled.map.validation.IssueLocation;

public final class IssueLocationCodec {
    private IssueLocationCodec() {}

    public static void write(RegistryFriendlyByteBuf buffer, IssueLocation location) {
        buffer.writeBoolean(location != null);
        if (location != null) {
            buffer.writeInt(location.x());
            buffer.writeInt(location.y());
            buffer.writeInt(location.z());
        }
    }

    public static IssueLocation read(RegistryFriendlyByteBuf buffer) {
        return buffer.readBoolean() ? new IssueLocation(buffer.readInt(), buffer.readInt(), buffer.readInt()) : null;
    }
}
