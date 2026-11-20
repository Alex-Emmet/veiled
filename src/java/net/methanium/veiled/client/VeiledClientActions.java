package net.methanium.veiled.client;

import java.util.UUID;

import net.methanium.veiled.client.network.ClientGameplayOutbox;
import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.methanium.veiled.network.payload.gameplay.meeting.ToggleHandPayload;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess;
import net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData;
import net.methanium.veiled.network.payload.gameplay.action.AnswerPromptPayload;
import net.methanium.veiled.network.payload.gameplay.action.SelectAbilityPayload;
import net.methanium.veiled.network.payload.gameplay.action.ClearAbilityDecisionPayload;
import net.methanium.veiled.network.payload.gameplay.action.PassAbilityPayload;
import net.methanium.veiled.network.payload.gameplay.meeting.NominatePayload;
import net.methanium.veiled.network.payload.match.CallEarlyEndPayload;

public final class VeiledClientActions {
    private VeiledClientActions() {}

    public static void selectAbility(UUID abilityInstance, AbilityTarget target) {
        var data = AbilityTargetData.from(target);
        ClientGameplayOutbox.submit(SelectAbilityPayload.CODEC, view -> abilityCurrent(view, abilityInstance),
            header -> new SelectAbilityPayload(header, header.matchId(), header.round(), abilityInstance, data));
    }

    public static void clearDecision(UUID abilityInstance) {
        ClientGameplayOutbox.submit(ClearAbilityDecisionPayload.CODEC, view -> abilityCurrent(view, abilityInstance),
            header -> new ClearAbilityDecisionPayload(header, header.matchId(), header.round(), abilityInstance));
    }

    public static void passAbility(UUID abilityInstance) {
        ClientGameplayOutbox.submit(PassAbilityPayload.CODEC, view -> abilityCurrent(view, abilityInstance),
            header -> new PassAbilityPayload(header, header.matchId(), header.round(), abilityInstance));
    }

    public static void nominate(UUID player) {
        ClientGameplayOutbox.submit(NominatePayload.CODEC, view -> view != null && view.nomination().available(),
            header -> new NominatePayload(header, header.matchId(), player));
    }

    public static void callEarlyEnd() {
        ClientGameplayOutbox.submit(CallEarlyEndPayload.CODEC, view -> view != null && view.earlyEndVote().canCall(),
            header -> new CallEarlyEndPayload(header, header.matchId()));
    }

    public static void selectRoleGuess(UUID abilityInstance, UUID player, String roleId) {
        selectAbility(abilityInstance, new AbilityTarget.PlayerRoleGuessTarget(player, roleId));
    }

    public static void selectGuessList(UUID abilityInstance, java.util.List<PlayerRoleGuess> guesses) {
        selectAbility(abilityInstance, new AbilityTarget.GuessListTarget(guesses));
    }

    public static void answerPrompt(UUID promptId, AbilityTarget target) {
        var data = AbilityTargetData.from(target);
        ClientGameplayOutbox.submit(AnswerPromptPayload.CODEC, view -> promptCurrent(view, promptId),
            header -> new AnswerPromptPayload(header, header.matchId(), promptId, false, data));
    }

    public static void skipPrompt(UUID promptId) {
        ClientGameplayOutbox.submit(AnswerPromptPayload.CODEC, view -> promptCurrent(view, promptId),
            header -> new AnswerPromptPayload(header, header.matchId(), promptId, true, AbilityTargetData.none()));
    }

    public static void toggleHand(HandState gesture) {
        ClientGameplayOutbox.submit(ToggleHandPayload.CODEC, view -> true, header -> new ToggleHandPayload(header, gesture));
    }

    private static boolean abilityCurrent(PlayerGameView view, UUID instance) {
        return view != null && view.abilities().stream().anyMatch(ability ->
            ability.instanceId().equals(instance) && !ability.selectionLocked());
    }

    private static boolean promptCurrent(PlayerGameView view, UUID promptId) {
        return view != null && view.prompts().stream().anyMatch(prompt -> prompt.promptId().equals(promptId) && prompt.canAnswer());
    }
}
