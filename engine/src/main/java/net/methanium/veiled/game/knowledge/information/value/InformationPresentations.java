package net.methanium.veiled.game.knowledge.information.value;

import java.util.Map;
import static net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming.*;
import static net.methanium.veiled.game.knowledge.information.value.InformationPresentation.SentenceKind.*;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;

public final class InformationPresentations {
    private static InformationPresentation role(InformationValueType type, InformationPresentation.SentenceKind kind,
            String sentence, net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming timing, boolean target,
            RoleArchetype archetype, String roleId) {
        return translated(type, kind, sentence, timing, target, archetype, "role.veiled." + roleId + ".name");
    }

    private static InformationPresentation translated(InformationValueType type,
            InformationPresentation.SentenceKind kind, String sentence,
            net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming timing, boolean target,
            RoleArchetype archetype, String label) {
        return new InformationPresentation(type, kind, sentence, timing, target, archetype, label);
    }

    private static final Map<String, InformationPresentation> PRESENTATIONS = Map.ofEntries(
        Map.entry("pariah_income_sent", role(InformationValueType.INTEGER, INTEGER, "pariah_income_sent", IMMEDIATE, true, null, "pariah")),
        Map.entry("pariah_income_received", role(InformationValueType.INTEGER, INTEGER, "pariah_income_received", IMMEDIATE, true, null, "pariah")),
        Map.entry("registrar_info", role(InformationValueType.BOOLEAN, BOOLEAN, "registrar", NEXT_MORNING, true, null, "registrar")),
        Map.entry("tracker_info", role(InformationValueType.INTEGER, INTEGER, "tracker", NEXT_MORNING, true, null, "tracker")),
        Map.entry("groundskeeper_info", role(InformationValueType.INTEGER, INTEGER, "groundskeeper", IMMEDIATE, false, null, "groundskeeper")),
        Map.entry("lunatic_identity", role(InformationValueType.ROLE, ROLE, "lunatic_identity", IMMEDIATE, true, null, "lunatic")),
        Map.entry("lunatic_succession", role(InformationValueType.PLAYER, PLAYER, "lunatic_succession", IMMEDIATE, true, null, "lunatic")),
        Map.entry("lunatic_fake_kill", role(InformationValueType.PLAYERS, PLAYER_LIST, "lunatic_choice", IMMEDIATE, true, null, "lunatic")),
        Map.entry("sentinel_info", role(InformationValueType.PLAYERS, PLAYER_LIST, "sentinel", NEXT_MORNING, true, null, "sentinel")),
        Map.entry("cartographer_info", role(InformationValueType.INTEGER, INTEGER, "cartographer", NEXT_MORNING, false, null, "cartographer")),
        Map.entry("potential_man_info", role(InformationValueType.RECEIVED_INFORMATION, RECEIVED_INFORMATION, "potential_action", NEXT_MORNING, false, null, "potential_man_villager")),
        Map.entry("goon_slot", role(InformationValueType.ARCHETYPE, ARCHETYPE, "goon_slot", IMMEDIATE, false, null, "goon")),
        Map.entry("goon_allegiance", role(InformationValueType.TEAM, TEAM, "goon_team", IMMEDIATE, false, null, "goon")),
        Map.entry("twin_pair", role(InformationValueType.PLAYER, PLAYER, "twin_pair", IMMEDIATE, false, null, "good_twin")),
        Map.entry("hostage_identity", role(InformationValueType.PLAYER, PLAYER, "hostage_identity", IMMEDIATE, false, null, "hostage")),
        Map.entry("auditor_info", role(InformationValueType.TEXT, VOTE_AUDIT, "auditor", NEXT_MORNING, true, null, "auditor")),
        Map.entry("apothecary_info", role(InformationValueType.BOOLEAN, BOOLEAN, "apothecary", NEXT_MORNING, true, null, "apothecary")),
        Map.entry("infiltrator_info", role(InformationValueType.PLAYERS, PLAYER_LIST, "infiltrator", NEXT_MORNING, true, null, "infiltrator")),
        Map.entry("instigator_safe_claims", translated(InformationValueType.ROLES, ROLE_LIST, "safe_claim", IMMEDIATE, false, null, "term.veiled.instigator.name")),
        Map.entry("snitch_safe_claims", role(InformationValueType.ROLES, ROLE_LIST, "snitch_safe_claim", IMMEDIATE, true, null, "snitch")),
        Map.entry("snitch_identity", role(InformationValueType.PLAYER, PLAYER, "snitch_identity", IMMEDIATE, false, null, "snitch")),
        Map.entry("steward_info", role(InformationValueType.PLAYER, PLAYER, "steward", IMMEDIATE, false, null, "steward")),
        Map.entry("knight_info", role(InformationValueType.PLAYERS, PLAYER_PAIR, "knight", IMMEDIATE, false, null, "knight")),
        Map.entry("noble_info", role(InformationValueType.PLAYERS, PLAYER_TRIPLE, "noble", IMMEDIATE, false, null, "noble")),
        Map.entry("shugenja_info", role(InformationValueType.BOOLEAN, BOOLEAN, "shugenja", IMMEDIATE, false, null, "shugenja")),
        Map.entry("seamstress_info", role(InformationValueType.BOOLEAN, BOOLEAN, "seamstress", NEXT_MORNING, false, null, "seamstress")),
        Map.entry("chambermaid_info", role(InformationValueType.INTEGER, COUNT_SENTENCE, "chambermaid", NEXT_MORNING, false, null, "chambermaid")),
        Map.entry("nightwatchman_info", role(InformationValueType.PLAYER, PLAYER, "nightwatchman", NEXT_MORNING, false, null, "nightwatchman")),
        Map.entry("washerwoman_info", role(InformationValueType.CANDIDATE_ROLE, CANDIDATE_ROLE, "candidate_role", IMMEDIATE, false, RoleArchetype.VILLAGER, "washerwoman")),
        Map.entry("librarian_info", role(InformationValueType.CANDIDATE_ROLE, CANDIDATE_ROLE, "candidate_role", IMMEDIATE, false, RoleArchetype.BURDENER, "librarian")),
        Map.entry("investigator_info", role(InformationValueType.CANDIDATE_ROLE, CANDIDATE_ROLE, "candidate_role", IMMEDIATE, false, RoleArchetype.ACCOMPLICE, "investigator")),
        Map.entry("chef_info", role(InformationValueType.INTEGER, INTEGER, "chef", IMMEDIATE, false, null, "chef")),
        Map.entry("clockmaker_info", role(InformationValueType.INTEGER, INTEGER, "clockmaker", IMMEDIATE, false, null, "clockmaker")),
        Map.entry("grandmother_setup", role(InformationValueType.PLAYER_ROLE_PAIRS, PLAYER_ROLE_PAIRS, "grandmother", IMMEDIATE, false, null, "grandmother")),
        Map.entry("godfather_info", role(InformationValueType.ROLES, ROLE_LIST, "godfather", IMMEDIATE, false, null, "godfather")),
        Map.entry("empath_info", role(InformationValueType.INTEGER, INTEGER, "empath", NEXT_MORNING, false, null, "empath")),
        Map.entry("bellkeeper_info", role(InformationValueType.BOOLEAN, BOOLEAN, "bellkeeper", NEXT_MORNING, false, null, "bellkeeper")),
        Map.entry("undertaker_info", role(InformationValueType.ROLE, ROLE, "undertaker", NEXT_MORNING, true, null, "undertaker")),
        Map.entry("oracle_info", role(InformationValueType.INTEGER, INTEGER, "oracle", NEXT_MORNING, false, null, "oracle")),
        Map.entry("town_crier_info", role(InformationValueType.BOOLEAN, BOOLEAN, "town_crier", NEXT_MORNING, false, null, "town_crier")),
        Map.entry("flowergirl_info", role(InformationValueType.BOOLEAN, BOOLEAN, "flowergirl", NEXT_MORNING, false, null, "flowergirl")),
        Map.entry("coroner_info", role(InformationValueType.BOOLEAN, BOOLEAN, "coroner", NEXT_MORNING, false, null, "coroner")),
        Map.entry("juggler_result", role(InformationValueType.INTEGER, INTEGER, "juggler", NEXT_MORNING, false, null, "juggler")),
        Map.entry("fortune_teller_info", role(InformationValueType.BOOLEAN, BOOLEAN, "fortune_teller", NEXT_MORNING, false, null, "fortune_teller")),
        Map.entry("dreamer_info", role(InformationValueType.ROLES, ROLE_PAIR, "dreamer", NEXT_MORNING, true, null, "dreamer")),
        Map.entry("ravenkeeper_info", role(InformationValueType.ROLE, ROLE, "ravenkeeper", IMMEDIATE, true, null, "ravenkeeper")),
        Map.entry("sage_info", role(InformationValueType.PLAYERS, PLAYER_PAIR, "sage", IMMEDIATE, false, null, "sage")),
        Map.entry("spy_grimoire", role(InformationValueType.GRIMOIRE, GRIMOIRE, "grimoire", IMMEDIATE, false, null, "spy")),
        Map.entry("lookout_info", role(InformationValueType.ROLES, ROLE_LIST, "lookout", NEXT_MORNING, true, null, "lookout")),
        Map.entry("hydra_execution_reveal", role(InformationValueType.ROLE, ROLE, "hydra_execution_reveal", IMMEDIATE, true, null, "hydra")),
        Map.entry("provocateur_registration_report", role(InformationValueType.ROLE, ROLE, "provocateur_vote_registration", NEXT_MORNING, true, null, "provocateur")),
        Map.entry("prosecutor_target", role(InformationValueType.PLAYER, PLAYER, "prosecutor_target", IMMEDIATE, false, null, "prosecutor")),
        Map.entry("provocateur_copy_report", role(InformationValueType.RECEIVED_INFORMATION, RECEIVED_INFORMATION, "provocateur_received_information", NEXT_MORNING, false, null, "provocateur")),
        Map.entry("provocateur_copy", role(InformationValueType.RECEIVED_INFORMATION, RECEIVED_INFORMATION, "provocateur_received_information", NEXT_MORNING, false, null, "provocateur"))
    );

    private InformationPresentations() {}
    public static Map<String, InformationPresentation> all() { return PRESENTATIONS; }
    public static InformationPresentation require(String sourceId) {
        if (sourceId.startsWith("collector_copy/")) {
            var original = require(sourceId.substring("collector_copy/".length()));
            return new InformationPresentation(original.valueType(), original.kind(), original.sentenceKey(), original.deliveryTiming(),
                original.usesTargetPlayer(), original.candidateArchetype(), "role.veiled.collector.name");
        }
        var presentation = PRESENTATIONS.get(sourceId);
        if (presentation == null) throw new IllegalArgumentException("No information presentation for " + sourceId);
        return presentation;
    }
}
