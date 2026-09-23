package net.methanium.veiled.client;

import java.util.UUID;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.PlayerRoleGuess;
import net.methanium.veiled.network.view.AbilityTargetData;
import net.methanium.veiled.network.payload.AnswerPromptPayload;
import net.methanium.veiled.network.payload.SelectAbilityPayload;

public final class VeiledClientActions {
    private VeiledClientActions() {}

    public static void selectAbility(UUID abilityInstance, AbilityTarget target) {
        ClientPlayNetworking.send(new SelectAbilityPayload(abilityInstance, AbilityTargetData.from(target)));
    }

    public static void selectRoleGuess(UUID abilityInstance, UUID player, String roleId) {
        selectAbility(abilityInstance, new AbilityTarget.PlayerRoleGuessTarget(player, roleId));
    }

    public static void selectGuessList(UUID abilityInstance, java.util.List<PlayerRoleGuess> guesses) {
        selectAbility(abilityInstance, new AbilityTarget.GuessListTarget(guesses));
    }

    public static void answerPrompt(UUID promptId, AbilityTarget target) {
        ClientPlayNetworking.send(new AnswerPromptPayload(promptId, false, AbilityTargetData.from(target)));
    }

    public static void skipPrompt(UUID promptId) {
        ClientPlayNetworking.send(new AnswerPromptPayload(promptId, true, AbilityTargetData.none()));
    }
}
