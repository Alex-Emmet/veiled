package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import java.util.UUID;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

interface ClientActionSink {
    void selectAbility(UUID abilityInstance, AbilityTarget target);
    void clearDecision(UUID abilityInstance);
    void passAbility(UUID abilityInstance);
    void nominate(UUID player);
    void callEarlyEnd();
    void answerPrompt(UUID prompt, AbilityTarget target);
    void skipPrompt(UUID prompt);
}
