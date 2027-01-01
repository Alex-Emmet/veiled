package net.methanium.veiled.client.session;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.*;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.network.view.gameplay.participant.AbilityView;
import net.methanium.veiled.network.view.gameplay.participant.PendingPromptView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;

public record ClientNightInput(
    Set<UUID> unresolvedAbilityIds,
    Set<UUID> answerablePromptIds,
    boolean hasRequiredChoice
) {
    public static final ClientNightInput NONE = new ClientNightInput(Set.of(), Set.of(), false);

    public ClientNightInput {
        unresolvedAbilityIds = Set.copyOf(unresolvedAbilityIds);
        answerablePromptIds = Set.copyOf(answerablePromptIds);
    }

    public static ClientNightInput from(PlayerGameView view) {
        if (view == null) return NONE;
        return from(view.phase(), view.abilities(), view.prompts());
    }

    static ClientNightInput from(MatchPhase phase, Iterable<AbilityView> abilities, Iterable<PendingPromptView> prompts) {
        if (phase != MatchPhase.NIGHT_SELECTION && phase != MatchPhase.NIGHT_RESOLUTION) return NONE;

        Set<UUID> abilityIds = new HashSet<>();
        Set<UUID> promptIds = new HashSet<>();
        boolean required = false;
        for (AbilityView ability : abilities) {
            if (ability.nightDecisionState() != NightDecisionState.UNRESOLVED) continue;
            abilityIds.add(ability.instanceId());
            required |= ability.choiceRequirement() == ChoiceRequirement.REQUIRED;
        }
        for (PendingPromptView prompt : prompts) {
            if (!prompt.canAnswer()) continue;
            promptIds.add(prompt.promptId());
            required |= prompt.choiceRequirement() == ChoiceRequirement.REQUIRED;
        }
        if (abilityIds.isEmpty() && promptIds.isEmpty()) return NONE;
        return new ClientNightInput(abilityIds, promptIds, required);
    }

    public int total() {
        return unresolvedAbilityIds.size() + answerablePromptIds.size();
    }

    public boolean pending() {
        return total() > 0;
    }

    /** Last night's own choice. Players have to remember it, so only its badge stays on the seat in the morning. */
    public static boolean over(PlayerGameView view, AbilityView ability) {
        return view.phase() != MatchPhase.NIGHT_SELECTION && view.phase() != MatchPhase.NIGHT_RESOLUTION
            && ability.nightDecisionState() != NightDecisionState.NOT_APPLICABLE && !ability.availableNow();
    }

    public boolean hasNewInputComparedTo(ClientNightInput previous) {
        ClientNightInput before = previous == null ? NONE : previous;
        return unresolvedAbilityIds.stream().anyMatch(id -> !before.unresolvedAbilityIds.contains(id))
            || answerablePromptIds.stream().anyMatch(id -> !before.answerablePromptIds.contains(id));
    }
}
