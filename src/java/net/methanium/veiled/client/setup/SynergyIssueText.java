package net.methanium.veiled.client.setup;

import net.methanium.veiled.client.presentation.*;

import net.methanium.veiled.client.*;

import java.util.List;
import net.minecraft.network.chat.Component;

public final class SynergyIssueText {
    private SynergyIssueText() {}

    public static Component message(String code, List<String> arguments) {
        Object[] localized = arguments.toArray();
        if (code.startsWith("roster.synergy.") && localized.length > 0)
            localized[0] = ClientText.role(arguments.getFirst());
        if (code.startsWith("roster.synergy.hunter_") && localized.length > 1)
            localized[1] = ClientText.role(arguments.get(1));
        return Component.translatable("validation.veiled." + code, localized);
    }
}
