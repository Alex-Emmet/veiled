package net.methanium.veiled.game;

import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.action.ResolutionContext;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.player.GamePlayer;

final class RoleAbilityTestSupport {
    private RoleAbilityTestSupport() {}

    static AbilityResolution resolve(GameSession session, GamePlayer actor, String abilityId,
            AbilityTarget target, GameEvent event) {
        var ability = new AbilityInstance(AbilityRegistry.get(abilityId));
        actor.abilities().add(ability);
        var intent = new AbilityIntent(actor.id(), ability.instanceId(), target);
        var effects = new ResolutionAccumulator();
        boolean successful = ability.definition().effect().resolve(
            new ResolutionContext(session, ability, event), intent, effects);
        return new AbilityResolution(ability, intent, effects, successful);
    }
}
