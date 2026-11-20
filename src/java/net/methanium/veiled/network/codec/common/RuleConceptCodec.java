package net.methanium.veiled.network.codec.common;

import java.util.EnumSet;
import java.util.Set;
import net.methanium.veiled.game.knowledge.presentation.RuleConcept;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class RuleConceptCodec {
    private RuleConceptCodec() {}

    public static void write(RegistryFriendlyByteBuf buffer, Set<RuleConcept> concepts) {
        buffer.writeVarInt(concepts.size());
        concepts.stream().sorted().forEach(buffer::writeEnum);
    }

    public static Set<RuleConcept> read(RegistryFriendlyByteBuf buffer) {
        int count = buffer.readVarInt();
        if (count < 0 || count > RuleConcept.values().length) throw new IllegalArgumentException("Invalid concept count");
        var concepts = EnumSet.noneOf(RuleConcept.class);
        for (int index = 0; index < count; index++) {
            if (!concepts.add(buffer.readEnum(RuleConcept.class))) throw new IllegalArgumentException("Duplicate rule concept");
        }
        return Set.copyOf(concepts);
    }
}
