package net.methanium.veiled.game.mechanics.win.model;

import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.content.role.definition.Team;

public final class WinRecipients {
    private WinRecipients() {}

    public static Team resolve(WinRecipient recipient, WinRuleContext context) {
        return switch (recipient) {
            case OWNER_TEAM -> context.owner().effectiveTeam();
            case GOOD -> Team.GOOD;
            case BAD -> Team.BAD;
            case OPPOSING_TEAM -> switch (context.owner().effectiveTeam()) {
                case GOOD -> Team.BAD;
                case BAD -> Team.GOOD;
                case NEUTRAL -> throw new IllegalStateException("Neutral role has no opposing team");
            };
        };
    }
}
