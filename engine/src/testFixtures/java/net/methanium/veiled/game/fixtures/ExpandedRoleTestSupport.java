package net.methanium.veiled.game.fixtures;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;

import java.util.List;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.content.core.CoreContent;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleInstance;

public final class ExpandedRoleTestSupport {
    private ExpandedRoleTestSupport() {}

    public static GameSession session(String... roles) {
        CoreContent.initialize();
        var session = TestSessionFactory.createConfiguredRoles(roles);
        for (var player : session.players()) assign(session, player, player.role().definition());
        return session;
    }

    public static void assign(GameSession session, GamePlayer player, RoleDefinition role) {
        PlayerTestAccess.setRole(player, new RoleInstance(role));
        PlayerTestAccess.nextRoleGeneration(player);
        PlayerTestAccess.clearAbilities(player);
        for (var id : role.abilityIds()) PlayerTestAccess.addAbility(player, session.newAbilityInstance(player, session.content().ability(id)));
    }

    public static AbilityInstance ability(GamePlayer player, String id) {
        return player.abilities().stream().filter(ability -> ability.definition().id().equals(id)).findFirst().orElseThrow();
    }

    public static AbilityResolution resolve(GameSession session, int actor, String id, AbilityTarget target) {
        var player = session.players().get(actor);
        var ability = ability(player, id);
        return resolve(session, player, ability, target);
    }

    public static AbilityResolution resolve(GameSession session, GamePlayer player, AbilityInstance ability, AbilityTarget target) {
        var intent = new AbilityIntent(player.id(), ability.instanceId(), target);
        return session.actions().admitted(intent) ? new AbilityExecutor(session).executePending(intent)
            : new AbilityExecutor(session).execute(intent, null);
    }

    public static AbilityResolution trigger(GameSession session, int actor, String id, GameEvent event) {
        var player = session.players().get(actor);
        var ability = ability(player, id);
        return session.executeTriggered(new AbilityIntent(player.id(), ability.instanceId(), new AbilityTarget.NoTarget()), event);
    }

    public static AbilityTarget.PlayerTarget target(GameSession session, int index) {
        return new AbilityTarget.PlayerTarget(session.players().get(index).id());
    }

    public static AbilityTarget.PlayerListTarget pair(GameSession session, int first, int second) {
        return new AbilityTarget.PlayerListTarget(List.of(session.players().get(first).id(), session.players().get(second).id()));
    }
    public static void decision(GameSession session, int actor, String id, AbilityDecisionRecord.DecisionKind kind) {
        session.ledger().abilityDecision(session.factContext(), new AbilityDecisionRecord(session.players().get(actor).id(),
            java.util.UUID.randomUUID(), id, kind, new AbilityTarget.NoTarget()));
    }

}
