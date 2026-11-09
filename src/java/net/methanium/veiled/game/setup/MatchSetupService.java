package net.methanium.veiled.game.setup;

import java.util.ArrayList;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRoster;

public final class MatchSetupService {
    private final GameSession session;

    public MatchSetupService(GameSession session) { this.session = session; }

    public void initialize(RoleRoster roster) {
        if (session.possibleRoleIds().contains("snake_charmer")) {
            for (var role : session.possibleRoleIds().stream().map(session.content()::role).toList()) {
                if (role.archetype() == net.methanium.veiled.game.role.RoleArchetype.INSTIGATOR
                        && !net.methanium.veiled.game.role.apparent.ApparentRoleProfiles.supports(role.id()))
                    throw new IllegalArgumentException("Snake Charmer does not yet support apparent " + role.id());
                if (role.archetype() == net.methanium.veiled.game.role.RoleArchetype.INSTIGATOR)
                    net.methanium.veiled.game.role.apparent.ApparentRoleProfiles.definitions(session, role.id());
            }
        }
        net.methanium.veiled.game.core.CoreNextRoleSetup.initializeMatchState(session, roster);
        var shuffled = new ArrayList<>(session.random(net.methanium.veiled.game.RandomDomain.SETUP_INFORMATION)
            .shuffled(session.playersBySeat()));
        int lastSeat = session.map().playerSlots().size() - 1;
        for (int index = 0; index < shuffled.size(); index++) {
            int seat = shuffled.size() == 1 ? 0 : (int) Math.round((double) index * lastSeat / (shuffled.size() - 1));
            shuffled.get(index).setSeatIndex(seat);
        }

        for (GamePlayer player : session.players()) {
            RoleDefinition definition = roster.assignments().get(player.id());
            player.setRole(new RoleInstance(definition));
            for (String abilityId : definition.abilityIds()) {
                player.abilities().add(session.newAbilityInstance(player, session.content().ability(abilityId)));
            }
        }

        for (GamePlayer player : session.players()) {
            player.role().definition().setupHook().initialSetup(session, player, player.role());
            if (player.role().definition().id().equals("groundskeeper")
                    && (session.slot(player).house() == null || session.slot(player).house().radius() <= 0))
                throw new IllegalArgumentException("Groundskeeper requires an assigned house region");
        }
        net.methanium.veiled.game.core.CoreProposedCommitments.refreshPermissions(session);
        session.lunaticObservations().initialize();
    }
}
