package net.methanium.veiled.network.view;

public record PublicRuleArgumentView(String name, PublicRuleArgumentKind kind, String value) {
    public static PublicRuleArgumentView number(String name, int value) {
        return new PublicRuleArgumentView(name, PublicRuleArgumentKind.NUMBER, Integer.toString(value));
    }
    public static PublicRuleArgumentView role(String name, String value) {
        return new PublicRuleArgumentView(name, PublicRuleArgumentKind.ROLE, value);
    }
    public static PublicRuleArgumentView translation(String name, String value) {
        return new PublicRuleArgumentView(name, PublicRuleArgumentKind.TRANSLATION, value);
    }
}
