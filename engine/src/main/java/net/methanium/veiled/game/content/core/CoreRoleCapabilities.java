package net.methanium.veiled.game.content.core;

import static net.methanium.veiled.game.content.role.synergy.RoleCapability.*;

import net.methanium.veiled.game.content.role.synergy.RoleCapabilities;

final class CoreRoleCapabilities {
    private CoreRoleCapabilities() {}

    static void initialize() {
        for (String id : new String[] {"tribunal_kill", "marionettist_kill", "tyrant_kill"})
            RoleCapabilities.declare(id, INSTIGATOR_NIGHT_KILL, CAUSES_ATTRIBUTABLE_NIGHT_DEATH, CAUSES_ABILITY_ATTACK_DEATH, REQUIRES_LATER_NIGHT);
        RoleCapabilities.declare("vendetta_retaliation", CAUSES_ATTRIBUTABLE_NIGHT_DEATH, CAUSES_ABILITY_ATTACK_DEATH);
        RoleCapabilities.declare("pariah_nomination", APPLIES_POISONED);
        RoleCapabilities.declare("vigilant_guard", APPLIES_POISONED);
        RoleCapabilities.declare("groundskeeper_info", PRODUCES_MORNING_INFORMATION);
        RoleCapabilities.declare("floh_check", REQUIRES_LATER_NIGHT, CAUSES_ATTRIBUTABLE_NIGHT_DEATH,
            CAUSES_GOOD_NIGHT_DEATH, CAUSES_ABILITY_ATTACK_DEATH);
        RoleCapabilities.declare("suicide_bomber_detonate", CAUSES_ABILITY_ATTACK_DEATH);
        RoleCapabilities.declare("reaper_kill", REQUIRES_LATER_NIGHT);
        RoleCapabilities.declare("reaper_execution_attack", REQUIRES_LATER_NIGHT);
        for (String id : new String[] {"imp_kill", "shabaloth_kill", "po_kill", "greater_imp_kill", "fang_gu_kill",
                "hydra_resolve", "hitman_kill", "hunter_guess", "scythe_anchor", "scythe_step", "adder_poison",
                "headsman_kill", "mimic_kill", "reaper_kill", "reaper_execution_attack", "harbinger_kill", "potential_man_attempt"})
            RoleCapabilities.declare(id, INSTIGATOR_NIGHT_KILL, CAUSES_ABILITY_ATTACK_DEATH);
        for (String id : new String[] {"imp_kill", "shabaloth_kill", "po_kill", "greater_imp_kill", "fang_gu_kill",
                "hydra_resolve", "hitman_kill", "scythe_anchor", "scythe_step", "headsman_kill", "gambler_guess",
                "godfather_kill", "assassin_kill", "moonchild_choice", "witch_trigger"})
            RoleCapabilities.declare(id, CAUSES_ATTRIBUTABLE_NIGHT_DEATH);
        for (String id : new String[] {"moonchild_choice", "grandmother_death"})
            RoleCapabilities.declare(id, CAUSES_GOOD_NIGHT_DEATH);
        RoleCapabilities.declare("potential_man_attempt", APPLIES_POISONED);
        RoleCapabilities.declare("ballot_thief_choose", CAN_DIFFER_SHOWN_COUNTED_VOTE);
        RoleCapabilities.declare("forger_choose", MODIFIES_REGISTRATION);
        RoleCapabilities.declare("mimic_disguise", MODIFIES_REGISTRATION);
        for (String id : new String[] {"poisoner_poison", "taster_choose", "innkeeper_choose",
                "mourner_poison", "beloved_poison"})
            RoleCapabilities.declare(id, APPLIES_POISONED);
        RoleCapabilities.declare("hydra_resolve", APPLIES_POISONED, CAUSES_ABILITY_ATTACK_DEATH, SELECTS_NIGHT_TARGETS);
        RoleCapabilities.declare("adder_poison", APPLIES_POISONED, CAUSES_ABILITY_ATTACK_DEATH);
        RoleCapabilities.declare("devourer_devour", APPLIES_DEVOURED);
        for (String id : new String[] {"imp_kill", "shabaloth_kill", "po_kill", "greater_imp_kill",
                "fang_gu_kill", "hitman_kill", "hunter_guess", "scythe_anchor", "scythe_step",
                "headsman_kill", "godfather_kill", "assassin_kill",
                "moonchild_choice", "gambler_guess", "grandmother_death", "witch_trigger", "vote_curse_trigger",
                "plaguebearer_infect", "plaguebearer_spread", "tinkerer_morning_check", "tinkerer_meeting_check",
                "tinkerer_evening_check", "tinkerer_nominate_check", "tinkerer_nominated_check", "tinkerer_yes_vote_check",
                "tinkerer_board_check", "tinkerer_early_end_check", "tinkerer_targeted_check", "tinkerer_death_check"})
            RoleCapabilities.declare(id, CAUSES_ABILITY_ATTACK_DEATH);
        for (String id : new String[] {"fortune_teller_setup", "grandmother_setup"})
            RoleCapabilities.declare(id, PRODUCES_MORNING_INFORMATION);
        RoleCapabilities.declare("bellkeeper_info", PRODUCES_MORNING_INFORMATION);
        // Poison immunity is committed before other statuses in the same resolution step.
        for (String id : new String[] {"poisoner_poison", "taster_choose", "innkeeper_choose",
                "hydra_resolve", "adder_poison", "potential_man_attempt", "beloved_poison", "vigilant_guard"})
            RoleCapabilities.declare(id, APPLIES_PREVENTABLE_NIGHT_POISON);
        for (String id : new String[] {"snake_charmer_choose", "farmer_succession", "scarlet_woman_change",
                "imp_succession", "greater_imp_succession", "hydra_execution_succession", "fang_gu_kill"})
            RoleCapabilities.declare(id, CHANGES_ACTUAL_ROLE);
        // Grimoire snapshots, setup knowledge and Collector copies are not copyable night observations.
        for (String id : new String[] {"empath_info", "bellkeeper_info", "undertaker_info", "oracle_info",
                "town_crier_info", "flowergirl_info", "coroner_info", "juggler_result", "fortune_teller_info",
                "dreamer_info", "seamstress_info", "chambermaid_info", "nightwatchman_info", "ravenkeeper_info",
                "sage_info", "registrar_info", "tracker_info", "auditor_info", "apothecary_info", "infiltrator_info",
                "sentinel_info", "cartographer_info", "potential_man_info", "lookout_info"})
            RoleCapabilities.declare(id, PRODUCES_COPYABLE_NIGHT_OBSERVATION);
    }
}
