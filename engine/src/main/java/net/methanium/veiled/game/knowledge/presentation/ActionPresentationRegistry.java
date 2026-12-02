package net.methanium.veiled.game.knowledge.presentation;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;

public final class ActionPresentationRegistry {
    public static final String GENERIC = "generic";
    public static final String KILL = "kill";
    public static final String PROTECT = "protect";
    public static final String POISON = "poison";
    public static final String CURSE = "curse";
    public static final String INVESTIGATE = "investigate";
    public static final String GUESS = "guess";
    public static final String PICK_MASTER = "pick_master";
    public static final String NOMINATION_CANDIDATE = "nomination_candidate";
    public static final String MOONCHILD_CHOICE = "moonchild_choice";
    public static final String KLUTZ_CHOICE = "klutz_choice";

    private static final ActionPresentation GENERIC_PRESENTATION =
        new ActionPresentation(GENERIC);
    private static final Map<String, ActionPresentation> BY_ABILITY = new HashMap<>();
    private static final Map<String, ActionPresentation> BY_ID = new HashMap<>();

    private ActionPresentationRegistry() {}

    public static void register(String abilityId, String presentationId) {
        register(abilityId, new ActionPresentation(presentationId));
    }

    public static void register(String abilityId, ActionPresentation presentation) {
        AbilityRegistry.get(abilityId);
        registerPresentation(abilityId, presentation);
    }

    public static void registerCollective(String decisionId, String presentationId) {
        registerPresentation(decisionId, new ActionPresentation(presentationId));
    }

    private static void registerPresentation(String abilityId, ActionPresentation presentation) {
        Objects.requireNonNull(abilityId, "abilityId");
        Objects.requireNonNull(presentation, "presentation");
        ActionPresentation existing = BY_ID.putIfAbsent(presentation.id(), presentation);
        if (existing != null && !existing.equals(presentation)) {
            throw new IllegalStateException("Conflicting action presentation " + presentation.id());
        }
        if (!presentation.id().matches("[a-z0-9_./-]+")) {
            throw new IllegalArgumentException("Invalid action presentation ID: " + presentation.id());
        }
        ActionPresentation previous = BY_ABILITY.putIfAbsent(abilityId, presentation);
        if (previous != null && !previous.equals(presentation)) {
            throw new IllegalStateException("Ability " + abilityId + " already has presentation " + previous.id());
        }
    }

    public static ActionPresentation forAbility(String abilityId) {
        return BY_ABILITY.getOrDefault(abilityId, GENERIC_PRESENTATION);
    }

    public static String presentationIdForAbility(String abilityId) {
        return forAbility(abilityId).id();
    }

    public static String badgeIdForAbility(String abilityId) {
        return switch (abilityId) {
            case "bodyguard_guard" -> "protect_bodyguard";
            case "adder_poison" -> "adder_poison";
            case "tribunal_kill", "marionettist_kill", "tyrant_kill", "suicide_bomber_detonate",
                "slayer_shot", "godfather_kill", "assassin_kill", "imp_kill", "shabaloth_kill", "po_kill",
                "greater_imp_kill", "fang_gu_kill", "hydra_consensus", "hitman_kill", "hunter_guess",
                "scythe_anchor", "hostage_kill", "snake_charmer_choose", "registrar_info", "tracker_info",
                "collector_copy", "grave_robber_choose", "fortune_teller_info", "dreamer_info",
                "ravenkeeper_info", "seamstress_info", "chambermaid_info", "lookout_info",
                "apprentice_choose", "heir_patron", "misdirector_redirect", "vigilant_guard",
                "councillor_veto", "healer_protect", "monk_protect", "poisoner_poison", "gambler_guess",
                "juggler_guesses", "turncoat_choose", "heretic_name_role" -> abilityId;
            case "witch_curse" -> "witch_curse_action";
            case "vote_curse" -> "vote_curse_action";
            case "taster_choose" -> "protect_taster";
            case "innkeeper_choose" -> "protect_innkeeper";
            case "pardoner_choose" -> "protect_pardoner";
            case "professor_revive" -> "revive";
            case "advocate_choose" -> "advocate";
            case "agitator_choose" -> "agitator";
            case "fearmonger_choose" -> "fearmonger";
            case "exorcist_choose" -> "exorcist";
            case "nightwatchman_info" -> "nightwatchman";
            case "devourer_devour" -> "devoured";
            case "plaguebearer_infect" -> "plague_target";
            case "auditor_info" -> "auditor";
            case "apothecary_info" -> "apothecary";
            case "infiltrator_info" -> "infiltrator";
            case "sentinel_info" -> "sentinel";
            case "cartographer_info" -> "cartographer";
            case "forger_choose" -> "forger";
            case "censor_choose" -> "censor";
            case "ballot_thief_choose" -> "ballot_thief";
            case "headsman_kill" -> "headsman";
            case "mimic_kill" -> "mimic";
            case "reaper_kill" -> "reaper";
            case "harbinger_mark" -> "harbinger_mark";
            case "harbinger_kill" -> "harbinger_kill";
            case "potential_man_attempt" -> "potential_man";
            default -> switch (presentationIdForAbility(abilityId)) {
                case PICK_MASTER -> "butler";
                case MOONCHILD_CHOICE -> "moonchild";
                case KLUTZ_CHOICE -> "klutz";
                case KILL, PROTECT, POISON, CURSE, INVESTIGATE, GUESS -> presentationIdForAbility(abilityId);
                default -> "generic";
            };
        };
    }
    public static ActionPresentation byId(String id) { return BY_ID.getOrDefault(id, GENERIC_PRESENTATION); }
}
