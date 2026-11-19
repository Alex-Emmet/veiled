package net.methanium.veiled.client;

import net.methanium.veiled.client.session.*;

import java.util.UUID;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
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
        ClientPlayNetworking.send(new SelectAbilityPayload(matchId(), ClientGameState.view().round(), abilityInstance, AbilityTargetData.from(target)));
    }

    public static void clearDecision(UUID abilityInstance) {
        ClientPlayNetworking.send(new ClearAbilityDecisionPayload(matchId(), ClientGameState.view().round(), abilityInstance));
    }

    public static void passAbility(UUID abilityInstance) {
        ClientPlayNetworking.send(new PassAbilityPayload(matchId(), ClientGameState.view().round(), abilityInstance));
    }

    public static void nominate(UUID player) {
        ClientPlayNetworking.send(new NominatePayload(matchId(), player));
    }

    public static void confirmNightResponse() {
        var view = ClientGameState.view();
        ClientPlayNetworking.send(new net.methanium.veiled.network.payload.gameplay.action.ConfirmNightResponsePayload(
            matchId(), view.round(), view.nightResponse().requiredRevision()));
    }

    public static void callEarlyEnd() {
        ClientPlayNetworking.send(new CallEarlyEndPayload(matchId()));
    }

    public static void selectRoleGuess(UUID abilityInstance, UUID player, String roleId) {
        selectAbility(abilityInstance, new AbilityTarget.PlayerRoleGuessTarget(player, roleId));
    }

    public static void selectGuessList(UUID abilityInstance, java.util.List<PlayerRoleGuess> guesses) {
        selectAbility(abilityInstance, new AbilityTarget.GuessListTarget(guesses));
    }

    public static void answerPrompt(UUID promptId, AbilityTarget target) {
        ClientPlayNetworking.send(new AnswerPromptPayload(matchId(), promptId, false, AbilityTargetData.from(target)));
    }

    public static void skipPrompt(UUID promptId) {
        ClientPlayNetworking.send(new AnswerPromptPayload(matchId(), promptId, true, AbilityTargetData.none()));
    }

    private static UUID matchId() {
        var view = ClientGameState.view();
        if (view == null) throw new IllegalStateException("No active Veiled match view");
        return view.matchId();
    }
}
