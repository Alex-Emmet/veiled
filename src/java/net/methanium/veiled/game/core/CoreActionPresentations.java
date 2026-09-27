package net.methanium.veiled.game.core;

import static net.methanium.veiled.game.presentation.ActionPresentationRegistry.CURSE;
import static net.methanium.veiled.game.presentation.ActionPresentationRegistry.GUESS;
import static net.methanium.veiled.game.presentation.ActionPresentationRegistry.INVESTIGATE;
import static net.methanium.veiled.game.presentation.ActionPresentationRegistry.KILL;
import static net.methanium.veiled.game.presentation.ActionPresentationRegistry.MOONCHILD_CHOICE;
import static net.methanium.veiled.game.presentation.ActionPresentationRegistry.NOMINATION_CANDIDATE;
import static net.methanium.veiled.game.presentation.ActionPresentationRegistry.PLAYER_TARGET;
import static net.methanium.veiled.game.presentation.ActionPresentationRegistry.POISON;
import static net.methanium.veiled.game.presentation.ActionPresentationRegistry.PROTECT;

import net.methanium.veiled.game.presentation.ActionPresentationRegistry;

final class CoreActionPresentations {
    private CoreActionPresentations() {}

    static void initialize() {
        register(KILL, "slayer_shot", "godfather_kill", "assassin_kill", "imp_kill", "shabaloth_kill", "po_kill", "greater_imp_kill");
        ActionPresentationRegistry.register("monk_protect", PROTECT);
        register(POISON, "poisoner_poison");
        register(CURSE, "witch_curse", "vote_curse");
        register(INVESTIGATE, "fortune_teller_info", "dreamer_info", "ravenkeeper_info");
        register(GUESS, "gambler_guess", "juggler_guesses");
        register(NOMINATION_CANDIDATE, "advocate_choose", "agitator_choose");
        register(PLAYER_TARGET, "butler_pick_master");
        register(MOONCHILD_CHOICE, "moonchild_choice");
    }

    private static void register(String presentation, String... abilityIds) {
        for (String abilityId : abilityIds) ActionPresentationRegistry.register(abilityId, presentation);
    }
}
