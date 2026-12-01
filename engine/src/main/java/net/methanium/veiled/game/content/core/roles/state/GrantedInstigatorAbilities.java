package net.methanium.veiled.game.content.core.roles.state;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.PublicNoticeEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.intent.LockedNightAction;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.*;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.participant.player.GamePlayer.RoleMutation;

public final class GrantedInstigatorAbilities {
    private GrantedInstigatorAbilities() {}

    public static void refreshPermissions(GameSession session) {
        for (var actor : session.playersBySeat()) {
            if (actor.role() == null || actor.role().definition().archetype() != RoleArchetype.INSTIGATOR) continue;
            boolean hostage = session.players().stream().anyMatch(player -> player.role() != null
                && player.role().definition().id().equals("hostage"));
            if (hostage && actor.abilities().stream().noneMatch(ability -> ability.definition().id().equals("hostage_kill")))
                RoleMutation.grant(actor, session.newAbilityInstance(actor, session.content().ability("hostage_kill")));
            if (session.possibleRoleIds().contains("harbinger")
                    && actor.abilities().stream().noneMatch(ability -> ability.definition().id().equals("harbinger_kill")))
                RoleMutation.grant(actor, session.newAbilityInstance(actor, session.content().ability("harbinger_kill")));
        }
    }
}
