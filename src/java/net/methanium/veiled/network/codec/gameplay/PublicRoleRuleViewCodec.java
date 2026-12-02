package net.methanium.veiled.network.codec.gameplay;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.network.view.reference.PublicRoleRuleView;
import net.methanium.veiled.network.view.reference.PublicRuleArgumentView;
import net.methanium.veiled.network.view.reference.PublicRuleArgumentKind;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class PublicRoleRuleViewCodec {
    private PublicRoleRuleViewCodec() {}

    public static void writeList(RegistryFriendlyByteBuf buffer, List<PublicRoleRuleView> rules) {
        buffer.writeVarInt(rules.size());
        for (var rule : rules) {
            buffer.writeUtf(rule.ownerRoleId());
            buffer.writeUtf(rule.ruleId());
            buffer.writeVarInt(rule.arguments().size());
            for (var argument : rule.arguments()) {
                buffer.writeUtf(argument.name());
                buffer.writeEnum(argument.kind());
                buffer.writeUtf(argument.value());
            }
        }
    }

    public static List<PublicRoleRuleView> readList(RegistryFriendlyByteBuf buffer) {
        int count = buffer.readVarInt();
        if (count < 0 || count > 128) throw new IllegalArgumentException("Invalid public role rule count");
        List<PublicRoleRuleView> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String owner = buffer.readUtf(128);
            String id = buffer.readUtf(128);
            int argumentCount = buffer.readVarInt();
            if (argumentCount < 0 || argumentCount > 32)
                throw new IllegalArgumentException("Invalid public role rule argument count");
            List<PublicRuleArgumentView> arguments = new ArrayList<>(argumentCount);
            for (int j = 0; j < argumentCount; j++) arguments.add(new PublicRuleArgumentView(
                buffer.readUtf(128), buffer.readEnum(PublicRuleArgumentKind.class), buffer.readUtf(256)));
            result.add(new PublicRoleRuleView(owner, id, arguments));
        }
        return List.copyOf(result);
    }
}
