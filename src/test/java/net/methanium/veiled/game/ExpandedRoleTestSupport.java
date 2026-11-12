package net.methanium.veiled.game;

import java.util.List;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.action.AbilityExecutor;
import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.game.core.CoreContent;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleInstance;

final class ExpandedRoleTestSupport {
    private ExpandedRoleTestSupport() {}

    static GameSession session(String... roles) {
        CoreContent.initialize();
        var session = TestSessionFactory.createConfiguredRoles(roles);
        for (var player : session.players()) assign(session, player, player.role().definition());
        return session;
    }

    static void assign(GameSession session, GamePlayer player, RoleDefinition role) {
        player.setRole(new RoleInstance(role));
        player.nextRoleGeneration();
        player.abilities().clear();
        for (var id : role.abilityIds()) player.abilities().add(session.newAbilityInstance(player, session.content().ability(id)));
    }

    static AbilityInstance ability(GamePlayer player, String id) {
        return player.abilities().stream().filter(ability -> ability.definition().id().equals(id)).findFirst().orElseThrow();
    }

    static AbilityResolution resolve(GameSession session, int actor, String id, AbilityTarget target) {
        var player = session.players().get(actor);
        var ability = ability(player, id);
        var intent = new AbilityIntent(player.id(), ability.instanceId(), target);
        return session.actions().admitted(intent) ? new AbilityExecutor(session).executePending(intent)
            : new AbilityExecutor(session).execute(intent, null);
    }

    static AbilityResolution trigger(GameSession session, int actor, String id, GameEvent event) {
        var player = session.players().get(actor);
        var ability = ability(player, id);
        return session.executeTriggered(new AbilityIntent(player.id(), ability.instanceId(), new AbilityTarget.NoTarget()), event);
    }

    static AbilityTarget.PlayerTarget target(GameSession session, int index) {
        return new AbilityTarget.PlayerTarget(session.players().get(index).id());
    }

    static AbilityTarget.PlayerListTarget pair(GameSession session, int first, int second) {
        return new AbilityTarget.PlayerListTarget(List.of(session.players().get(first).id(), session.players().get(second).id()));
    }
}
