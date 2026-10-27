package net.methanium.veiled.game.win;

import net.methanium.veiled.game.role.Team;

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
