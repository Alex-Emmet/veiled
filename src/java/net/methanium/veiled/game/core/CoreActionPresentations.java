package net.methanium.veiled.game.core;

import static net.methanium.veiled.game.presentation.ActionPresentationRegistry.CHOOSE;
import static net.methanium.veiled.game.presentation.ActionPresentationRegistry.CURSE;
import static net.methanium.veiled.game.presentation.ActionPresentationRegistry.GUESS;
import static net.methanium.veiled.game.presentation.ActionPresentationRegistry.INVESTIGATE;
import static net.methanium.veiled.game.presentation.ActionPresentationRegistry.KILL;
import static net.methanium.veiled.game.presentation.ActionPresentationRegistry.POISON;
import static net.methanium.veiled.game.presentation.ActionPresentationRegistry.PROTECT;

import net.methanium.veiled.game.presentation.ActionPresentationRegistry;
import net.methanium.veiled.game.presentation.ActionPresentation;
import net.methanium.veiled.game.presentation.InteractionBinding;
import java.util.Set;

final class CoreActionPresentations {
    private CoreActionPresentations() {}

    static void initialize() {
        register(KILL, "slayer_shot", "godfather_kill", "assassin_kill", "imp_kill", "shabaloth_kill", "po_kill", "greater_imp_kill");
        ActionPresentationRegistry.register("monk_protect", new ActionPresentation(PROTECT,
            Set.of(InteractionBinding.MENU, InteractionBinding.HOTBAR), 30));
        register(POISON, "poisoner_poison");
        register(CURSE, "witch_curse", "vote_curse_choose");
        register(INVESTIGATE, "fortune_teller_info", "dreamer_info", "ravenkeeper_info");
        register(GUESS, "gambler_guess", "juggler_guesses");
        register(CHOOSE, "advocate_choose", "agitator_choose", "butler_choose", "moonchild_choice");
    }

    private static void register(String presentation, String... abilityIds) {
        for (String abilityId : abilityIds) ActionPresentationRegistry.register(abilityId, presentation);
    }
}
