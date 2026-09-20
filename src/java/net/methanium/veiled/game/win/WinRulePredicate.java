package net.methanium.veiled.game.win;

@FunctionalInterface
public interface WinRulePredicate {
    boolean matches(WinRuleContext context);
}
