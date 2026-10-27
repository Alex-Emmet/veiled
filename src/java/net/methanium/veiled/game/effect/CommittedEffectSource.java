package net.methanium.veiled.game.effect;

import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

public record CommittedEffectSource(UUID actor, int roleGeneration, UUID abilityInstanceId,
        String roleId, String abilityId, Team team, RoleArchetype archetype) {
    public static CommittedEffectSource from(GameSession session, AbilityResolution result) {
        var role = session.player(result.intent().actorId()).role().definition();
        return new CommittedEffectSource(result.intent().actorId(), result.ability().roleGeneration(),
            result.ability().instanceId(), role.id(), result.ability().definition().id(),
            session.player(result.intent().actorId()).effectiveTeam(), role.archetype());
    }
}
