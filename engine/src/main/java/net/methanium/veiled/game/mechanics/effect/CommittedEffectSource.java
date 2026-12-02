package net.methanium.veiled.game.mechanics.effect;

import net.methanium.veiled.game.session.state.*;

import java.util.UUID;
import net.methanium.veiled.game.history.action.ActionExecutionId;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

public record CommittedEffectSource(UUID actor, int roleGeneration, UUID abilityInstanceId,
        String roleId, String abilityId, Team team, RoleArchetype archetype, ActionExecutionId executionId) {
    public CommittedEffectSource(UUID actor, int roleGeneration, UUID abilityInstanceId,
            String roleId, String abilityId, Team team, RoleArchetype archetype) {
        this(actor, roleGeneration, abilityInstanceId, roleId, abilityId, team, archetype, null);
    }

    public static CommittedEffectSource from(GameSession session, AbilityResolution result) {
        var role = session.player(result.intent().actorId()).role().definition();
        return new CommittedEffectSource(result.intent().actorId(), result.ability().roleGeneration(),
            result.ability().instanceId(), role.id(), result.ability().definition().id(),
            session.player(result.intent().actorId()).effectiveTeam(), role.archetype(), result.executionId());
    }
}
