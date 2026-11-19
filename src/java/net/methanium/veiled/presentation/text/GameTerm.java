package net.methanium.veiled.presentation.text;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

public enum GameTerm {
    GOOD_VICTORY("good_victory"), EVIL_VICTORY("evil_victory"),
    COUNTS("counts"), MAY("may"), NEUTRAL("neutral", "archetype.veiled.neutral"),
    REGISTRATION("registration"), TRUE_IDENTITY("true_identity"),
    GOOD("good", "team.veiled.good"), EVIL("evil", "team.veiled.bad"),
    VILLAGER("villager", "archetype.veiled.villager"),
    BURDENER("burdener", "archetype.veiled.burdener"),
    ACCOMPLICE("accomplice", "archetype.veiled.accomplice"),
    INSTIGATOR("instigator", "archetype.veiled.instigator"),
    IN_PLAY("in_play"), NEIGHBOUR("neighbour"), ALIVE_NEIGHBOUR("alive_neighbour"),
    BASE_VOTE("base_vote"), VALID_YES_VOTE("valid_yes_vote"), PASSING_THRESHOLD("passing_threshold"),
    PLACEMENT_SCORE("placement_score"),
    QUALIFY_FOR_EXECUTION_BOARD("qualify_for_execution_board"), EXECUTION_BOARD("execution_board"),
    UNSTOPPABLE("unstoppable"), SAFE("safe"), POISONED("poisoned", "status.veiled.poisoned"),
    UNRELIABLE_INFORMATION("unreliable_information"), GRIMOIRE("grimoire", "ui.veiled.grimoire"),
    SUCCESSION("succession"), RETURN_TO_LIFE("return_to_life"), NOMINATION("nomination"),
    NOMINATOR("nominator"), NOMINEE("nominee"), EXECUTION("execution"), LIVING("living"),
    DEAD("dead", "status.veiled.dead"), EFFECTIVE_VOTE("effective_vote"),
    INSTIGATOR_NIGHT_KILL("instigator_night_kill"), APPARENT_ROLE("apparent_role"),
    POSSIBLE_ROLE("possible_role"), DUD_ABILITY("dud_ability"), ACTIVE_NIGHT_ABILITY("active_night_ability"),
    PASS("pass"), SAFE_CLAIM("safe_claim"), LINEAGE("lineage"), ROLE_STATE("role_state"),
    PROTECTION("protection"), NIGHT_KILL("night_kill"), EVIL_NIGHT_KILL("evil_night_kill"),
    REDIRECTION("redirection"), TINKERER_CHANCE("tinkerer_chance"),
    TINKERER_ANY_TIME("tinkerer_any_time"),
    LOCKED_ACTION("locked_action"), LIVING_AT_RESOLUTION("living_at_resolution"),
    UNINTERRUPTED_LIFE("uninterrupted_life"), PUBLICLY_ALIVE("publicly_alive"),
    ATTACK_RECEPTION("attack_reception"), TARGET_CHANGE("target_change"),
    ABILITY_MUTATION("ability_mutation"), DEVOURED("devoured", "status.veiled.devoured");

    private static final Map<String, GameTerm> BY_ID = Arrays.stream(values())
        .collect(Collectors.toUnmodifiableMap(GameTerm::id, Function.identity()));
    private final String id;
    private final String nameTranslationKey;

    GameTerm(String id) { this(id, "term.veiled." + id + ".name"); }

    GameTerm(String id, String nameTranslationKey) {
        this.id = id;
        this.nameTranslationKey = nameTranslationKey;
    }

    public String id() { return id; }
    public String nameTranslationKey() { return nameTranslationKey; }
    public String descriptionTranslationKey() { return "term.veiled." + id + ".description"; }

    public static GameTerm require(String id) {
        GameTerm term = BY_ID.get(id);
        if (term == null) throw new IllegalArgumentException("Unknown Veiled term: " + id);
        return term;
    }
}
