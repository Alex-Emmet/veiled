package net.methanium.veiled.game.session.contract;

public record MatchNotice(Kind kind, String titleKey, String subtitleKey, String argument, String group) {
    public enum Kind {
        INFORMATION, PHASE, NOMINATION, ROLE_ASSIGNMENT, PUBLIC_DECLARATION,
        LIFE_EVENT, REQUIRED_CHOICE, GAME_END, ERROR
    }
}
