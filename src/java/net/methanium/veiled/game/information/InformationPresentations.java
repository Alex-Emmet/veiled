package net.methanium.veiled.game.information;

import java.util.Map;

import static net.methanium.veiled.game.ability.DeliveryTiming.*;
import static net.methanium.veiled.game.information.InformationPresentation.SentenceKind.*;
import net.methanium.veiled.game.role.RoleArchetype;

public final class InformationPresentations {
    private static final Map<String, InformationPresentation> PRESENTATIONS = Map.ofEntries(
        Map.entry("instigator_safe_claims", new InformationPresentation(InformationValueType.ROLES, ROLE_LIST, "safe_claim", IMMEDIATE, false, null)),
        Map.entry("snitch_safe_claims", new InformationPresentation(InformationValueType.ROLES, ROLE_LIST, "snitch_safe_claim", IMMEDIATE, true, null)),
        Map.entry("snitch_identity", new InformationPresentation(InformationValueType.PLAYER, PLAYER, "snitch_identity", IMMEDIATE, false, null)),
        Map.entry("steward_info", new InformationPresentation(InformationValueType.PLAYER, PLAYER, "steward", IMMEDIATE, false, null)),
        Map.entry("knight_info", new InformationPresentation(InformationValueType.PLAYERS, PLAYER_PAIR, "knight", IMMEDIATE, false, null)),
        Map.entry("noble_info", new InformationPresentation(InformationValueType.PLAYERS, PLAYER_TRIPLE, "noble", IMMEDIATE, false, null)),
        Map.entry("shugenja_info", new InformationPresentation(InformationValueType.BOOLEAN, BOOLEAN, "shugenja", IMMEDIATE, false, null)),
        Map.entry("seamstress_info", new InformationPresentation(InformationValueType.BOOLEAN, BOOLEAN, "seamstress", NEXT_MORNING, false, null)),
        Map.entry("chambermaid_info", new InformationPresentation(InformationValueType.INTEGER, COUNT_SENTENCE, "chambermaid", NEXT_MORNING, false, null)),
        Map.entry("nightwatchman_info", new InformationPresentation(InformationValueType.PLAYER, PLAYER, "nightwatchman", NEXT_MORNING, false, null)),
        Map.entry("washerwoman_info", new InformationPresentation(InformationValueType.CANDIDATE_ROLE, CANDIDATE_ROLE, "candidate_role", IMMEDIATE, false, RoleArchetype.VILLAGER)),
        Map.entry("librarian_info", new InformationPresentation(InformationValueType.CANDIDATE_ROLE, CANDIDATE_ROLE, "candidate_role", IMMEDIATE, false, RoleArchetype.BURDENER)),
        Map.entry("investigator_info", new InformationPresentation(InformationValueType.CANDIDATE_ROLE, CANDIDATE_ROLE, "candidate_role", IMMEDIATE, false, RoleArchetype.ACCOMPLICE)),
        Map.entry("chef_info", new InformationPresentation(InformationValueType.INTEGER, INTEGER, "chef", IMMEDIATE, false, null)),
        Map.entry("clockmaker_info", new InformationPresentation(InformationValueType.INTEGER, INTEGER, "clockmaker", IMMEDIATE, false, null)),
        Map.entry("grandmother_setup", new InformationPresentation(InformationValueType.PLAYER_ROLE_PAIRS, PLAYER_ROLE_PAIRS, "grandmother", IMMEDIATE, false, null)),
        Map.entry("godfather_info", new InformationPresentation(InformationValueType.ROLES, ROLE_LIST, "godfather", IMMEDIATE, false, null)),
        Map.entry("empath_info", new InformationPresentation(InformationValueType.INTEGER, INTEGER, "empath", NEXT_MORNING, false, null)),
        Map.entry("undertaker_info", new InformationPresentation(InformationValueType.ROLE, ROLE, "undertaker", NEXT_MORNING, true, null)),
        Map.entry("oracle_info", new InformationPresentation(InformationValueType.INTEGER, INTEGER, "oracle", NEXT_MORNING, false, null)),
        Map.entry("town_crier_info", new InformationPresentation(InformationValueType.BOOLEAN, BOOLEAN, "town_crier", NEXT_MORNING, false, null)),
        Map.entry("flowergirl_info", new InformationPresentation(InformationValueType.BOOLEAN, BOOLEAN, "flowergirl", NEXT_MORNING, false, null)),
        Map.entry("coroner_info", new InformationPresentation(InformationValueType.BOOLEAN, BOOLEAN, "coroner", NEXT_MORNING, false, null)),
        Map.entry("juggler_result", new InformationPresentation(InformationValueType.INTEGER, INTEGER, "juggler", NEXT_MORNING, false, null)),
        Map.entry("fortune_teller_info", new InformationPresentation(InformationValueType.BOOLEAN, BOOLEAN, "fortune_teller", NEXT_MORNING, false, null)),
        Map.entry("dreamer_info", new InformationPresentation(InformationValueType.ROLES, ROLE_PAIR, "dreamer", NEXT_MORNING, true, null)),
        Map.entry("ravenkeeper_info", new InformationPresentation(InformationValueType.ROLE, ROLE, "ravenkeeper", IMMEDIATE, true, null)),
        Map.entry("sage_info", new InformationPresentation(InformationValueType.PLAYERS, PLAYER_PAIR, "sage", IMMEDIATE, false, null)),
        Map.entry("spy_grimoire", new InformationPresentation(InformationValueType.GRIMOIRE, GRIMOIRE, "grimoire", IMMEDIATE, false, null)),
        Map.entry("lookout_info", new InformationPresentation(InformationValueType.ROLES, ROLE_LIST, "lookout", NEXT_MORNING, true, null)),
        Map.entry("hydra_execution_reveal", new InformationPresentation(InformationValueType.ROLE, ROLE, "hydra_execution_reveal", IMMEDIATE, true, null)),
        Map.entry("provocateur_registration_report", new InformationPresentation(InformationValueType.ROLE, ROLE, "provocateur_vote_registration", NEXT_MORNING, true, null)),
        Map.entry("prosecutor_target", new InformationPresentation(InformationValueType.PLAYER, PLAYER, "prosecutor_target", IMMEDIATE, false, null)),
        Map.entry("provocateur_copy", new InformationPresentation(InformationValueType.RECEIVED_INFORMATION,
            RECEIVED_INFORMATION, "provocateur_received_information", NEXT_MORNING, false, null))
    );

    private InformationPresentations() {}

    public static InformationPresentation require(String abilityId) {
        var presentation = PRESENTATIONS.get(abilityId);
        if (presentation == null) throw new IllegalArgumentException("No information presentation for " + abilityId);
        return presentation;
    }
}
