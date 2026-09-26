package net.methanium.veiled.client;

import java.util.UUID;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.PlayerRoleGuess;
import net.methanium.veiled.network.view.AbilityTargetData;
import net.methanium.veiled.network.payload.AnswerPromptPayload;
import net.methanium.veiled.network.payload.SelectAbilityPayload;
import net.methanium.veiled.network.payload.ClearAbilityDecisionPayload;
import net.methanium.veiled.network.payload.PassAbilityPayload;
import net.methanium.veiled.network.payload.NominatePayload;
import net.methanium.veiled.network.payload.SetNightReadyPayload;

public final class VeiledClientActions {
    private VeiledClientActions() {}

    public static void selectAbility(UUID abilityInstance, AbilityTarget target) {
        ClientPlayNetworking.send(new SelectAbilityPayload(matchId(), abilityInstance, AbilityTargetData.from(target)));
    }

    public static void clearDecision(UUID abilityInstance) {
        ClientPlayNetworking.send(new ClearAbilityDecisionPayload(matchId(), abilityInstance));
    }

    public static void passAbility(UUID abilityInstance) {
        ClientPlayNetworking.send(new PassAbilityPayload(matchId(), abilityInstance));
    }

    public static void setNightReady(boolean ready) {
        ClientPlayNetworking.send(new SetNightReadyPayload(matchId(), ready));
    }

    public static void nominate(UUID player) {
        ClientPlayNetworking.send(new NominatePayload(matchId(), player));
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
