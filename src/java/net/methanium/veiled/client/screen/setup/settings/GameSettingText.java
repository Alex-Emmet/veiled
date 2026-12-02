package net.methanium.veiled.client.screen.setup.settings;

import java.util.Locale;
import java.util.Optional;

import net.methanium.veiled.config.settings.GameSettingDefinition;
import net.methanium.veiled.config.settings.GameSettingType;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

public final class GameSettingText {
    private GameSettingText() {}

    public static String snakeCase(String id) {
        return id.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }

    public static String labelKey(GameSettingDefinition definition) {
        return "setting.veiled." + snakeCase(definition.id());
    }

    static Component choice(GameSettingDefinition definition, String value) {
        return Component.translatable("setting.veiled." + snakeCase(definition.id()) + "."
            + value.toLowerCase(Locale.ROOT));
    }

    static Optional<Component> tooltip(GameSettingDefinition definition) {
        MutableComponent result = Component.empty();
        String semanticKey = labelKey(definition) + ".tooltip";
        boolean hasAny = false;
        if (Language.getInstance().has(semanticKey)) {
            result.append(Component.translatable(semanticKey));
            hasAny = true;
        }
        if (definition.type() == GameSettingType.TICKS) {
            if (hasAny) result.append("\n\n");
            result.append(Component.translatable("screen.veiled.game_settings.duration_hint"));
            hasAny = true;
        }
        return hasAny ? Optional.of(result) : Optional.empty();
    }
}
