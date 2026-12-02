package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import java.util.UUID;
import net.methanium.veiled.client.VeiledClientActions;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

final class NetworkClientActionSink implements ClientActionSink {
    static final NetworkClientActionSink INSTANCE = new NetworkClientActionSink();
    private NetworkClientActionSink() {}
    @Override public void selectAbility(UUID id, AbilityTarget target) { VeiledClientActions.selectAbility(id, target); }
    @Override public void clearDecision(UUID id) { VeiledClientActions.clearDecision(id); }
    @Override public void passAbility(UUID id) { VeiledClientActions.passAbility(id); }
    @Override public void nominate(UUID player) { VeiledClientActions.nominate(player); }
    @Override public void callEarlyEnd() { VeiledClientActions.callEarlyEnd(); }
    @Override public void answerPrompt(UUID prompt, AbilityTarget target) { VeiledClientActions.answerPrompt(prompt, target); }
    @Override public void skipPrompt(UUID prompt) { VeiledClientActions.skipPrompt(prompt); }
}
