package net.methanium.veiled.game.ability;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.player.GamePlayer;

public final class AbilityAvailability {
    private AbilityAvailability() {}

    public static final AbilityAvailabilityRule ALWAYS = context -> true;
    public static final AbilityAvailabilityRule NOT_FIRST_NIGHT = context -> context.session().round() > 0;
    public static final AbilityAvailabilityRule EVERY_SECOND_NIGHT = context -> context.session().round() % 2 == 1;
    public static final AbilityAvailabilityRule FIRST_DAY_ONLY = context -> context.session().round() == 1
        && context.session().phase() == MatchPhase.FREE_DAY;

    public static AbilityAvailabilityRule livingAtLeast(int amount) {
        return context -> context.session().players().stream().filter(GamePlayer::alive).count() >= amount;
    }
}
