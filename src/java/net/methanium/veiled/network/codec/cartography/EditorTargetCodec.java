package net.methanium.veiled.network.codec.cartography;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.authoring.target.EditorTargetKind;

public final class EditorTargetCodec {
    private EditorTargetCodec() {}

    public static void write(RegistryFriendlyByteBuf buffer, EditorTarget target) {
        buffer.writeEnum(target.kind());
        if (target.kind().indexed()) buffer.writeVarInt(target.index());
    }

    public static EditorTarget read(RegistryFriendlyByteBuf buffer) {
        EditorTargetKind kind = buffer.readEnum(EditorTargetKind.class);
        return new EditorTarget(kind, kind.indexed() ? buffer.readVarInt() : 0);
    }
}
