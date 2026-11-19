package net.methanium.veiled.config.settings;

import net.methanium.veiled.config.model.GameConfigs;

import java.util.List;

public record ConfigDocumentation(String settingId, String translationKey, String descriptionKey, String scope, String defaultValue) {
    public static List<ConfigDocumentation> settings() {
        var defaults = GameConfigs.standard();
        return GameSettingCatalog.all().stream().map(setting -> {
            String key = "setting.veiled." + setting.id().replaceAll("([a-z0-9])([A-Z])", "$1_$2")
                .toLowerCase(java.util.Locale.ROOT);
            return new ConfigDocumentation(setting.id(), key, key + ".tooltip",
                setting.ownerRoleId().map(id -> "role " + id).orElse("match"),
                setting.inputValue(setting.configuredValue(defaults)));
        }).toList();
    }

    public static String markdown() {
        var text = new StringBuilder("# Settings reference\n\nGenerated from `GameSettingCatalog` and `GameConfigs.standard()`. "
            + "Regenerate with `bash gradlew generateConfigDocumentation`.\n\n"
            + "Map game defaults and waiting-room overrides support these identifiers. Waiting-room overrides take precedence. "
            + "Durations accept `t`, `s`, or `m`. Tooltip keys are optional translations.\n\n"
            + "| Setting | Default | Scope | Label key |\n| --- | --- | --- | --- |\n");
        for (var setting : settings()) text.append("| `").append(setting.settingId()).append("` | `")
            .append(setting.defaultValue()).append("` | ").append(setting.scope()).append(" | `")
            .append(setting.translationKey()).append("` |\n");
        return text.toString();
    }

    public static void main(String[] args) throws java.io.IOException {
        java.nio.file.Files.writeString(java.nio.file.Path.of(args[0]), markdown());
    }
}
