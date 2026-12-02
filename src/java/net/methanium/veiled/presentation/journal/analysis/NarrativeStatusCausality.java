package net.methanium.veiled.presentation.journal.analysis;

import java.util.Map;
import java.util.Set;
import net.methanium.veiled.presentation.text.GameTerm;

final class NarrativeStatusCausality {
    private static final Map<String, Rule> BY_TRIGGER = Map.of(
        "vote_curse_trigger", new Rule("vote_curse", "vote curse", TriggerKind.QUALIFIED_EFFECTIVE_YES,
            Set.of(GameTerm.EFFECTIVE_VOTE, GameTerm.NOMINATION, GameTerm.PASSING_THRESHOLD)),
        "witch_trigger", new Rule("witch_curse", "curse", TriggerKind.NOMINATION,
            Set.of(GameTerm.NOMINATION, GameTerm.LIVING)));

    private NarrativeStatusCausality() {}
    static Rule forTrigger(String abilityId) { return BY_TRIGGER.get(abilityId); }

    static String statusName(String statusId) {
        return BY_TRIGGER.values().stream().filter(rule -> rule.statusId().equals(statusId))
            .map(Rule::displayName).findFirst().orElse(null);
    }

    enum TriggerKind { QUALIFIED_EFFECTIVE_YES, NOMINATION }
    record Rule(String statusId, String displayName, TriggerKind triggerKind, Set<GameTerm> terminology) {}
}
