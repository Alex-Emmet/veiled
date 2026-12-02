package net.methanium.veiled.presentation.recap;

import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.network.recap.RecapProtocol;
import net.methanium.veiled.presentation.recap.model.RecapMessage;

/** Semantic message contracts. Translation resources are trusted application data. */
public final class RecapPresentationRegistry {
    private enum Type { PLAYER, ROLE, TEXT, NUMBER, NESTED, SEQUENCE, COMPOSITION, TEAM, ARCHETYPE, TERM }
    private static final Type P = Type.PLAYER, R = Type.ROLE, T = Type.TEXT, N = Type.NUMBER,
        M = Type.NESTED, S = Type.SEQUENCE, C = Type.COMPOSITION;
    private static final Map<String, List<Type>> CONTRACTS = contracts();
    private static final Set<String> RESOURCE_NAMES = resourceNames();

    private RecapPresentationRegistry() {}

    public static RecapMessage endingTitle(String id) {
        String key = "result.veiled.ending." + id + ".title";
        return RecapMessage.of(CONTRACTS.containsKey(key) ? key : "result.veiled.ending.unknown.title");
    }
    public static RecapMessage abilityName(String key) {
        return RecapMessage.of(key != null && RESOURCE_NAMES.contains(key) && key.startsWith("ability.veiled.")
            ? key : "result.veiled.value.unknown_ability");
    }
    public static RecapMessage statusName(String id) {
        String key = "status.veiled." + id;
        return RecapMessage.of(RESOURCE_NAMES.contains(key) ? key : "result.veiled.value.unknown_status");
    }
    public static String roleNameKey(String id) {
        String key = "role.veiled." + id + ".name";
        return RESOURCE_NAMES.contains(key) ? key : "result.veiled.value.unknown_role";
    }
    public static String roleNameKey(net.methanium.veiled.presentation.recap.model.RecapRole role) {
        return RESOURCE_NAMES.contains(role.nameKey()) && role.nameKey().startsWith("role.veiled.")
            ? role.nameKey() : roleNameKey(role.id());
    }

    public static void validate(RecapMessage message) {
        validate(message, 0);
    }

    public static void validateTemplates(Map<String, String> translations) {
        for (var contract : CONTRACTS.entrySet()) {
            String template = translations.get(contract.getKey());
            if (template == null) throw new IllegalArgumentException("Missing recap template: " + contract.getKey());
            var markup = java.util.regex.Pattern.compile("\\[\\[.*?]]").matcher(template);
            while (markup.find()) if (markup.group().contains("%")) throw new IllegalArgumentException("Placeholder inside markup: " + contract.getKey());
            var slots = new HashSet<Integer>();
            for (var part : net.methanium.veiled.presentation.text.TranslationTemplate.parse(template, contract.getValue().size()))
                if (part instanceof net.methanium.veiled.presentation.text.TranslationTemplate.Slot slot) slots.add(slot.index());
            if (slots.size() != contract.getValue().size()) throw new IllegalArgumentException("Unused recap argument: " + contract.getKey());
            for (var token : net.methanium.veiled.presentation.text.VeiledMarkup.parse(template).tokens()) {
                if (token.kind() == net.methanium.veiled.presentation.text.VeiledMarkup.TokenKind.ROLE
                        && !translations.containsKey("role.veiled." + token.id() + ".name")) throw new IllegalArgumentException("Unknown recap role reference");
            }
            if ((contract.getKey().endsWith(".chain_after") || contract.getKey().endsWith(".chain_subject") || contract.getKey().endsWith(".clause"))
                    && template.matches(".*[.!?]$")) throw new IllegalArgumentException("Sentence punctuation in recap phrase");
        }
    }

    private static void validate(RecapMessage message, int depth) {
        if (message == null || depth > RecapProtocol.LIMITS.maxTextDepth())
            throw new IllegalArgumentException("Invalid recap message depth");
        List<Type> types = CONTRACTS.get(message.key());
        if (types == null && RESOURCE_NAMES.contains(message.key()) && (message.key().startsWith("ability.veiled.")
                || message.key().startsWith("team.veiled.") || message.key().startsWith("archetype.veiled.")
                || message.key().startsWith("status.veiled.")))
            types = List.of();
        if (types == null || types.size() != message.arguments().size())
            throw new IllegalArgumentException("Unknown recap key or argument count: " + message.key());
        for (int i = 0; i < types.size(); i++) {
            var argument = message.arguments().get(i);
            boolean valid = switch (types.get(i)) {
                case PLAYER -> argument instanceof RecapMessage.Player;
                case ROLE -> argument instanceof RecapMessage.Role role && role.id().matches("[a-z0-9_]{1,128}");
                case TEXT -> argument instanceof RecapMessage.Text;
                case NUMBER -> argument instanceof RecapMessage.Number;
                case NESTED -> argument instanceof RecapMessage.Nested;
                case SEQUENCE -> argument instanceof RecapMessage.Sequence;
                case COMPOSITION -> argument instanceof RecapMessage.Nested || argument instanceof RecapMessage.Sequence;
                case TEAM -> argument instanceof RecapMessage.TeamRef;
                case ARCHETYPE -> argument instanceof RecapMessage.ArchetypeRef;
                case TERM -> argument instanceof RecapMessage.TermRef;
            };
            if (!valid) throw new IllegalArgumentException("Invalid argument " + i + " for " + message.key());
            if (argument instanceof RecapMessage.Nested nested) validate(nested.value(), depth + 1);
            if (argument instanceof RecapMessage.Sequence sequence) {
                if (sequence.values().size() > RecapProtocol.LIMITS.maxListEntries())
                    throw new IllegalArgumentException("Recap sequence exceeds limit");
                for (var item : sequence.values()) validate(item, depth + 1);
            }
        }
    }

    private static Set<String> resourceNames() {
        Set<String> common = null;
        for (String locale : List.of("en_us", "de_de")) {
            String path = "/assets/veiled/lang/" + locale + ".json";
            try (var input = RecapPresentationRegistry.class.getResourceAsStream(path)) {
                if (input == null) throw new IllegalStateException("Missing language resource " + path);
                var json = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
                Set<String> names = new HashSet<>();
                for (String key : json.keySet()) {
                    if ((key.startsWith("role.veiled.") || key.startsWith("ability.veiled."))
                            && key.endsWith(".name")) names.add(key);
                    if (key.startsWith("team.veiled.") || key.startsWith("archetype.veiled.")) names.add(key);
                    if (key.startsWith("status.veiled.")) names.add(key);
                }
                if (common == null) common = names; else common.retainAll(names);
            } catch (java.io.IOException e) {
                throw new IllegalStateException("Cannot load language resource " + path, e);
            }
        }
        return Set.copyOf(common);
    }

    private static void add(Map<String, List<Type>> map, String keys, Type... types) {
        for (String key : keys.split(" ")) {
            if (map.put("result.veiled." + key, List.of(types)) != null)
                throw new IllegalStateException("Duplicate recap key " + key);
        }
    }

    private static Map<String, List<Type>> contracts() {
        Map<String, List<Type>> m = new HashMap<>();
        add(m, "details_unavailable");
        add(m, "winning.good winning.bad winning.aborted vote.yes vote.no ending.unknown.title value.no_match history.board.threshold_failed history.board.not_placed history.information.unreliable ballot.reason.no_ghost_vote ballot.reason.devoured_unattributed ballot.reason.first_yes_cancelled_unattributed");
        String endings = "standard_good_no_instigator standard_bad_final_three mayor_no_execution trap_maker_attacked saint_executed heretic_execution goblin_execution fearmonger_execution prosecutor_execution martyr_executed demagogue_executions turncoat_execution klutz_chose_evil mastermind_execution good_twin_executed general_deadline hitman_contract_complete hunter_trophies devourer_threshold plaguebearer_infection";
        String modifiers = "scarlet_succession imp_succession greater_imp_succession hydra_succession fang_gu_jump snake_charm mastermind_hold mayor_hold twin_bond general_objective hitman_unfinished vendetta_aftermath execution_pardon execution_veto fool_survival death_deferred night_deferred ability_devoured borrowed_rule redirected_succession decisive_registration";
        String interactions = "pardon_mayor veto_mayor pardon_saint_mayor scarlet_hitman scarlet_martyr scarlet_saint scarlet_heretic scarlet_general scarlet_good mastermind_execution mastermind_no_execution mastermind_saint heretic_saint mayor_general registration_klutz registration_heretic hydra_good imp_evil";
        for (String id : endings.split(" ")) add(m, "ending." + id + ".title ending." + id + ".phrase ending." + id + ".chain_subject");
        for (String id : modifiers.split(" ")) add(m, "modifier." + id + ".title modifier." + id + ".phrase modifier." + id + ".chain_after");
        add(m, "ending.unknown.chain_subject ending.hitman_contract_complete.chain_object");
        add(m, "modifier.snake_charm.chain_subject modifier.scarlet_succession.chain_subject");
        for (String id : interactions.split(" ")) add(m, "interaction." + id + ".title interaction." + id + ".clause");
        add(m, "ending.hitman_contract_complete.clause ending.trap_maker_attacked.clause ending.standard_good_no_instigator.subtitle");
        add(m, "ending.mayor_no_execution.subtitle ending.trap_maker_attacked.subtitle ending.saint_executed.subtitle ending.goblin_execution.subtitle ending.good_twin_executed.subtitle ending.general_deadline.subtitle ending.hitman_contract_complete.subtitle ending.plaguebearer_infection.subtitle", P);
        add(m, "ending.standard_bad_final_three.subtitle", P, R);
        add(m, "ending.heretic_execution.subtitle", P, R, P);
        add(m, "ending.fearmonger_execution.subtitle ending.prosecutor_execution.subtitle ending.demagogue_executions.subtitle ending.turncoat_execution.subtitle ending.klutz_chose_evil.subtitle ending.mastermind_execution.subtitle", P, P);
        add(m, "ending.martyr_executed.subtitle ending.hunter_trophies.subtitle ending.devourer_threshold.subtitle", P, N);
        add(m, "modifier.scarlet_succession.subtitle modifier.snake_charm.subtitle", P, R, P);
        add(m, "modifier.imp_succession.subtitle modifier.greater_imp_succession.subtitle modifier.hydra_succession.subtitle modifier.fang_gu_jump.subtitle modifier.mastermind_hold.subtitle modifier.twin_bond.subtitle modifier.execution_pardon.subtitle modifier.execution_veto.subtitle modifier.execution_pardon.blocked_saint.subtitle", P, P);
        add(m, "modifier.general_objective.subtitle modifier.hitman_unfinished.subtitle modifier.vendetta_aftermath.subtitle modifier.fool_survival.subtitle modifier.death_deferred.subtitle modifier.night_deferred.subtitle modifier.mastermind_hold.released.subtitle", P);
        add(m, "modifier.mayor_hold.subtitle", P, M);
        add(m, "modifier.ability_devoured.subtitle", P, P, M);
        add(m, "modifier.borrowed_rule.subtitle modifier.borrowed_rule.ending.subtitle", P, R);
        add(m, "modifier.redirected_succession.subtitle", P, P, P);
        add(m, "modifier.redirected_succession.fallback.subtitle", P, P);
        add(m, "modifier.decisive_registration.subtitle", P, R, P);
        add(m, "modifier.decisive_registration.team.subtitle", P, Type.TEAM, P);
        add(m, "modifier.decisive_registration.detail.subtitle", P, R, R);
        add(m, "modifier.twin_bond.released.subtitle", P, M);
        add(m, "ending.shared_execution.subtitle", P, M, M);
        add(m, "ending.inherited_progress.subtitle", P, R, P);
        add(m, "ending.claim_owner.subtitle", P, R);
        add(m, "ending.claim.subtitle");
        add(m, "value.unknown_ability value.unknown_role value.unknown_status value.direction.clockwise value.direction.counterclockwise");
        add(m, "history.aborted");
        add(m, "modifier.blocked_claim.subtitle modifier.released_claim.subtitle", P, M);
        add(m, "history.win_blocked history.win_released history.win_withdrawn", P, M);
        add(m, "history.information.registration_team", P, Type.TEAM, Type.TEAM);
        add(m, "history.information.registration_archetype", P, Type.ARCHETYPE, Type.ARCHETYPE);
        add(m, "history.information.unreliable.poisoned history.information.unreliable.dud_ability history.information.unreliable.devoured history.information.unreliable.forced");
        add(m, "chain.enabled chain.delayed chain.sequence chain.sequence_joint chain.gave_way chain.overcome chain.history_joint_decision chain.before_interaction list.pair", C, C);
        add(m, "chain.joint_decision", C);
        add(m, "history.start.actual", P, R);
        add(m, "history.start.apparent history.role_change", P, R, R);
        add(m, "history.execution.died history.execution.survived history.death history.revival history.board.added", P);
        add(m, "history.nomination_interrupted history.nomination_unavailable history.board.replaced", P, P);
        add(m, "history.nomination", P, P, N, N, M);
        add(m, "history.choice", P, S, M);
        add(m, "history.pass history.choice_without_target history.action.cancelled history.resolution.applied history.resolution.no_effect history.resolution.passed history.resolution.invalidated history.resolution.cancelled_at_match_end history.information.delivered history.information.terminal", P, M);
        add(m, "history.resolution.interrupted history.resolution.interrupted_after_effects", P, M);
        add(m, "history.information.mechanical", M);
        add(m, "history.outcome", M);
        add(m, "history.status", P, M);
        add(m, "history.information.subject", P, S, M, M);
        add(m, "history.information.source", P, M, M);
        add(m, "history.information.subject_unknown_source", P, S, M);
        add(m, "history.information.generated history.information.generated_undelivered", P, M);
        add(m, "history.information.registration", P, R, R);
        add(m, "history.protected history.attacked", P);
        add(m, "history.team_change", P, Type.TEAM, Type.TEAM);
        add(m, "history.information.after_outcome");
        add(m, "history.information.source_starting history.information.source_night history.information.source_morning history.information.source_free_day history.information.source_meeting history.information.source_return_home history.information.source_match_end", N);
        add(m, "history.information.not_delivered", M, P);
        add(m, "history.board.blocked", M);
        add(m, "history.admin_input", T, P);
        add(m, "history.role_change.admin", P, R, R, T);
        add(m, "history.admin_execution", M, T);
        add(m, "value.player", P); add(m, "value.role", R); add(m, "value.number", N); add(m, "value.text", T);
        add(m, "value.list", S); add(m, "value.player_role", P, R); add(m, "value.candidates", S, R); add(m, "value.received", P, M);
        add(m, "value.team", Type.TEAM); add(m, "value.archetype", Type.ARCHETYPE); add(m, "value.term", Type.TERM);
        add(m, "ballot.reason.master_without_base_yes ballot.reason.master_unlocked ballot.reason.master_intervention ballot.reason.devoured", P);
        add(m, "ballot.reason.first_yes_cancelled ballot.reason.forced_yes", P, M);
        add(m, "ballot.reason.forced_yes_rule", P, R);
        add(m, "history.board.score_required", N, N);
        add(m, "history.board.qualification_block", P, R);
        add(m, "history.board.threshold_bypassed history.board.qualification_blocked history.board.nominee_dead history.board.already_on_board history.board.score_too_low");
        for (String key : List.of("shugenja.clockwise", "shugenja.anticlockwise", "bellkeeper.yes", "bellkeeper.no"))
            m.put("knowledge.veiled." + key, List.of());
        for (String key : List.of("seamstress.same", "seamstress.different", "chambermaid.none", "chambermaid.one", "chambermaid.both", "knight"))
            m.put("knowledge.veiled." + key, List.of(P, P));
        m.put("knowledge.veiled.noble", List.of(P, P, P));
        for (String key : List.of("steward", "nightwatchman", "snitch_identity")) m.put("knowledge.veiled." + key, List.of(P));
        for (String key : List.of("apothecary.yes", "apothecary.no", "auditor.no_votes", "auditor.matched", "auditor.differed", "infiltrator.none"))
            m.put("knowledge.veiled." + key, List.of(N, P));
        m.put("knowledge.veiled.infiltrator", List.of(N, P, S));
        m.put("knowledge.veiled.safe_claim.one", List.of(S)); m.put("knowledge.veiled.safe_claim.many", List.of(S));
        m.put("knowledge.veiled.role_article", List.of(R)); m.put("knowledge.veiled.snitch_safe_claim", List.of(P, S));
        add(m, "ballot.title", P, P);
        add(m, "ballot.vote ballot.vote.pending", P, M); add(m, "ballot.vote.modified", P, M, M, M);
        add(m, "ballot.vote.modified_unexplained ballot.vote.pending_master", P, M, M);
        add(m, "ballot.vote.not_reached ballot.vote.ineligible", P);
        return Map.copyOf(m);
    }
}
