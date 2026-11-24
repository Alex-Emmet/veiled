package net.methanium.veiled.client.session;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.*;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.network.view.gameplay.participant.AbilityView;
import net.methanium.veiled.network.view.gameplay.participant.ChoiceProgressView;
import net.methanium.veiled.network.view.gameplay.participant.ChoiceViewState;
import net.methanium.veiled.network.view.gameplay.participant.PendingPromptView;

final class ClientNightInputTest {
    @Test
    void unresolvedOptionalAbilityIsPendingButNotRequired() {
        ClientNightInput input = ClientNightInput.from(MatchPhase.NIGHT_SELECTION,
            List.of(ability(UUID.randomUUID(), ChoiceRequirement.OPTIONAL, NightDecisionState.UNRESOLVED)), List.of());

        assertTrue(input.pending());
        assertFalse(input.hasRequiredChoice());
        assertEquals(1, input.total());
    }

    @Test
    void resolvedAbilitiesDoNotCount() {
        ClientNightInput input = ClientNightInput.from(MatchPhase.NIGHT_SELECTION, List.of(
            ability(UUID.randomUUID(), ChoiceRequirement.REQUIRED, NightDecisionState.SELECTED),
            ability(UUID.randomUUID(), ChoiceRequirement.OPTIONAL, NightDecisionState.PASSED),
            ability(UUID.randomUUID(), ChoiceRequirement.REQUIRED, NightDecisionState.NOT_APPLICABLE)), List.of());

        assertFalse(input.pending());
    }

    @Test
    void answerableResolutionPromptCountsAsNightInput() {
        ClientNightInput input = ClientNightInput.from(MatchPhase.NIGHT_RESOLUTION, List.of(),
            List.of(prompt(UUID.randomUUID(), ChoiceRequirement.REQUIRED, true)));

        assertTrue(input.pending());
        assertTrue(input.hasRequiredChoice());
    }

    @Test
    void ordinaryAndDeferredPromptsCountTogetherDuringResolution() {
        var ordinary = prompt(UUID.randomUUID(), ChoiceRequirement.REQUIRED, true);
        var deferred = new PendingPromptView(UUID.randomUUID(), ordinary.ownerId(), "test", "test.name",
            "test.description", "test", TargetSpec.none(), PromptVisibility.PRIVATE, ChoiceRequirement.REQUIRED,
            10, true, java.util.Set.of(), new ChoiceProgressView(ChoiceViewState.AWAITING_INPUT, null, "test.timing"));
        var first = ClientNightInput.from(MatchPhase.NIGHT_RESOLUTION, List.of(), List.of(ordinary));
        var mixed = ClientNightInput.from(MatchPhase.NIGHT_RESOLUTION, List.of(), List.of(ordinary, deferred));

        assertEquals(2, mixed.total());
        assertTrue(mixed.hasNewInputComparedTo(first));
    }

    @Test
    void nonAnswerablePromptDoesNotCount() {
        ClientNightInput input = ClientNightInput.from(MatchPhase.NIGHT_RESOLUTION, List.of(),
            List.of(prompt(UUID.randomUUID(), ChoiceRequirement.REQUIRED, false)));

        assertFalse(input.pending());
    }

    @Test
    void daytimePromptDoesNotBecomeNightHudInput() {
        ClientNightInput input = ClientNightInput.from(MatchPhase.FREE_DAY, List.of(),
            List.of(prompt(UUID.randomUUID(), ChoiceRequirement.REQUIRED, true)));

        assertFalse(input.pending());
    }

    @Test
    void replacementPromptIsNewInput() {
        ClientNightInput first = ClientNightInput.from(MatchPhase.NIGHT_RESOLUTION, List.of(),
            List.of(prompt(UUID.randomUUID(), ChoiceRequirement.REQUIRED, true)));
        ClientNightInput second = ClientNightInput.from(MatchPhase.NIGHT_RESOLUTION, List.of(),
            List.of(prompt(UUID.randomUUID(), ChoiceRequirement.REQUIRED, true)));

        assertTrue(second.hasNewInputComparedTo(first));
    }

    private static AbilityView ability(UUID id, ChoiceRequirement requirement, NightDecisionState state) {
        return new AbilityView(id, "test", "test.name", "test.description", "test", 1, TargetSpec.none(),
            null, requirement, state, false, true, true);
    }

    private static PendingPromptView prompt(UUID id, ChoiceRequirement requirement, boolean canAnswer) {
        return new PendingPromptView(id, UUID.randomUUID(), "test", "test.name", "test.description", "test",
            TargetSpec.none(), PromptVisibility.PRIVATE, requirement, Long.MAX_VALUE, canAnswer);
    }
}
