package net.methanium.veiled.game.content.description;

public sealed interface PublicRuleArgument {
    String name();

    record NumberValue(String name, int value) implements PublicRuleArgument {}
    record RoleValue(String name, String roleId) implements PublicRuleArgument {}
    record TranslationValue(String name, String translationKey) implements PublicRuleArgument {}
}
