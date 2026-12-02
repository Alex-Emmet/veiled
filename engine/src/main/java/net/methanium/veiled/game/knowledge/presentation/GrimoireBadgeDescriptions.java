package net.methanium.veiled.game.knowledge.presentation;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

public final class GrimoireBadgeDescriptions {
    private static final Logger LOGGER = Logger.getLogger(GrimoireBadgeDescriptions.class.getName());
    private static final Set<String> UNKNOWN = ConcurrentHashMap.newKeySet();
    private static final Set<String> IDS = Set.of(
        "adder_kill", "adder_poison", "advocate", "agitator",
        "apothecary", "apprentice_choose", "assassin_kill", "auditor",
        "ballot_thief", "butler", "cartographer", "censor",
        "chambermaid_info", "collector_copy", "councillor_veto", "curse",
        "devoured", "dreamer_info", "exorcist", "fang_gu_kill",
        "fearmonger", "forger", "fortune_teller_info", "gambler_guess",
        "generic", "godfather_kill", "grave_robber_choose", "greater_imp_kill",
        "guess", "harbinger_kill", "harbinger_mark", "headsman",
        "healer_protect", "heir_patron", "heretic_name_role", "hitman_kill",
        "hostage_kill", "hostes_protect", "hunter_guess", "hydra_consensus",
        "imp_kill", "infiltrator", "investigate", "juggler_guesses",
        "kill", "klutz", "lookout_info", "lunatic_kill",
        "marionettist_kill", "mimic", "misdirector_redirect", "monk_protect",
        "moonchild", "nightwatchman", "plague_target", "po_kill",
        "poison", "poisoner_poison", "potential_man", "protect",
        "protect_bodyguard", "protect_innkeeper", "protect_pardoner", "protect_taster",
        "ravenkeeper_info", "reaper", "registrar_info", "revive",
        "scythe_anchor", "seamstress_info", "sentinel", "shabaloth_kill",
        "slayer_shot", "snake_charmer_choose", "suicide_bomber_detonate", "tracker_info",
        "tribunal_kill", "turncoat_choose", "tyrant_kill", "vigilant_guard",
        "vote_curse_action", "witch_curse_action"
    );

    private GrimoireBadgeDescriptions() {}

    public static String translationKey(String id) {
        if (IDS.contains(id)) return "knowledge.veiled.grimoire.badge." + id;
        if (UNKNOWN.add(id)) LOGGER.warning("Unknown Grimoire badge ID: " + id);
        return "knowledge.veiled.grimoire.badge.unknown";
    }
}
