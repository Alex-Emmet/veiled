package net.methanium.veiled.config.validation;

import java.util.List;

public record ConfigValidationIssue(String code, String settingId, List<String> arguments) {
    public ConfigValidationIssue(String code) { this(code, "", List.of()); }
    public ConfigValidationIssue(String code, String settingId, String... arguments) {
        this(code, settingId, List.of(arguments));
    }
    public ConfigValidationIssue { arguments = List.copyOf(arguments); }
    public String translationKey() {
        return "validation.veiled.game_config." + code;
    }
}
