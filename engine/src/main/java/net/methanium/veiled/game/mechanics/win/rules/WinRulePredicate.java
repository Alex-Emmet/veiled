package net.methanium.veiled.game.mechanics.win.rules;

@FunctionalInterface
public interface WinRulePredicate {
    boolean matches(WinRuleContext context);
}
