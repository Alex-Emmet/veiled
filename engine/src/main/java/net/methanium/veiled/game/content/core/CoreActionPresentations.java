package net.methanium.veiled.game.content.core;

import static net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry.CURSE;
import static net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry.GUESS;
import static net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry.INVESTIGATE;
import static net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry.KILL;
import static net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry.MOONCHILD_CHOICE;
import static net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry.NOMINATION_CANDIDATE;
import static net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry.PICK_MASTER;
import static net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry.POISON;
import static net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry.PROTECT;

import net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry;

final class CoreActionPresentations {
    private CoreActionPresentations() {}

    static void initialize() {
        register(KILL, "tribunal_kill", "marionettist_kill", "tyrant_kill");
        register(INVESTIGATE, "snake_charmer_choose", "registrar_info", "tracker_info", "collector_copy", "grave_robber_choose");
        register(PICK_MASTER, "apprentice_choose", "heir_patron");
        register(CURSE, "misdirector_redirect");
        register(PROTECT, "vigilant_guard", "councillor_veto");
        register(PROTECT, "healer_protect");
        register(KILL, "suicide_bomber_detonate");
        register(KILL, "slayer_shot", "godfather_kill", "assassin_kill", "imp_kill", "shabaloth_kill", "po_kill", "greater_imp_kill", "fang_gu_kill");
        ActionPresentationRegistry.registerCollective("hydra_consensus", KILL);
        ActionPresentationRegistry.register("monk_protect", PROTECT);
        register(POISON, "poisoner_poison");
        register(CURSE, "witch_curse", "vote_curse");
        register(INVESTIGATE, "fortune_teller_info", "dreamer_info", "ravenkeeper_info", "seamstress_info", "chambermaid_info");
        register(GUESS, "gambler_guess", "juggler_guesses");
        register(NOMINATION_CANDIDATE, "advocate_choose", "agitator_choose");
        register(PICK_MASTER, "butler_pick_master");
        register(MOONCHILD_CHOICE, "moonchild_choice");
        register(INVESTIGATE, "exorcist_choose", "nightwatchman_info");
        ActionPresentationRegistry.register("klutz_choice", new net.methanium.veiled.game.knowledge.presentation.ActionPresentation(
            ActionPresentationRegistry.KLUTZ_CHOICE, "public.veiled.klutz.choice"));
        register(PROTECT, "professor_revive");
        register(PROTECT, "taster_choose", "innkeeper_choose", "pardoner_choose", "bodyguard_guard");
        register(POISON, "adder_poison");
        register(INVESTIGATE, "lookout_info");
        register(NOMINATION_CANDIDATE, "fearmonger_choose");
        register(KILL, "hitman_kill", "hunter_guess", "scythe_anchor");
        register(GUESS, "turncoat_choose", "heretic_name_role");
        register(INVESTIGATE, "devourer_devour", "plaguebearer_infect");
        register(INVESTIGATE, "auditor_info", "apothecary_info", "infiltrator_info");
        register(KILL, "headsman_kill");
        register(INVESTIGATE, "sentinel_info", "forger_choose", "censor_choose");
        register(KILL, "mimic_kill", "reaper_kill", "harbinger_kill", "hostage_kill", "potential_man_attempt");
        register(CURSE, "ballot_thief_choose");
        ActionPresentationRegistry.register("cartographer_info", "cartographer");
        ActionPresentationRegistry.register("harbinger_mark", "harbinger_mark");
        ActionPresentationRegistry.register("ice_witch_defer", "ice_witch");
    }

    private static void register(String presentation, String... abilityIds) {
        for (String abilityId : abilityIds) ActionPresentationRegistry.register(abilityId, presentation);
    }
}
