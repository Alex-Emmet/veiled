package net.methanium.veiled.config;

public record ConfigValidationIssue(String code) {
    public String translationKey() {
        return "validation.veiled.game_config." + code;
    }
}
