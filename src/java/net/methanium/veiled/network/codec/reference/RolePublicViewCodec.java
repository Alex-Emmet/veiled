package net.methanium.veiled.network.codec.reference;

import net.methanium.veiled.network.codec.common.RuleConceptCodec;
import net.methanium.veiled.network.view.gameplay.publicview.RolePublicView;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class RolePublicViewCodec {
    private RolePublicViewCodec() {}

    public static void write(RegistryFriendlyByteBuf buffer, RolePublicView value) {
        buffer.writeUtf(value.id());
        buffer.writeUtf(value.name());
        buffer.writeUtf(value.timing());
        buffer.writeUtf(value.ability());
        buffer.writeUtf(value.afterDeath());
        buffer.writeUtf(value.team());
        buffer.writeUtf(value.archetype());
        buffer.writeVarInt(value.complexity());
        buffer.writeVarInt(value.stability());
        buffer.writeVarInt(value.mimicry());
        RuleConceptCodec.write(buffer, value.concepts());
    }

    public static RolePublicView read(RegistryFriendlyByteBuf buffer) {
        return new RolePublicView(buffer.readUtf(), buffer.readUtf(), buffer.readUtf(), buffer.readUtf(), buffer.readUtf(),
            buffer.readUtf(), buffer.readUtf(), buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), RuleConceptCodec.read(buffer));
    }
}
