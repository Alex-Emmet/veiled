package net.methanium.veiled.game.content.setup;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;

public final class MatchSetupService {
    private final GameSession session;

    public MatchSetupService(GameSession session) { this.session = session; }

    public void initialize(RoleRoster roster) {
        if (session.possibleRoleIds().contains("snake_charmer")) {
            for (var role : session.possibleRoleIds().stream().map(session.content()::role).toList()) {
                if (role.archetype() == net.methanium.veiled.game.content.role.definition.RoleArchetype.INSTIGATOR
                        && !net.methanium.veiled.game.content.role.apparent.ApparentRoleProfiles.supports(role.id()))
                    throw new IllegalArgumentException("Snake Charmer does not yet support apparent " + role.id());
                if (role.archetype() == net.methanium.veiled.game.content.role.definition.RoleArchetype.INSTIGATOR)
                    net.methanium.veiled.game.content.role.apparent.ApparentRoleProfiles.definitions(session, role.id());
            }
        }
        net.methanium.veiled.game.content.core.roles.setup.HitmanRoleSetup.initializeMatchState(session, roster);
        var shuffled = new ArrayList<>(session.random(net.methanium.veiled.game.session.random.RandomDomain.SETUP_INFORMATION)
            .shuffled(session.playersBySeat()));
        int lastSeat = session.map().playerSlots().size() - 1;
        for (int index = 0; index < shuffled.size(); index++) {
            int seat = shuffled.size() == 1 ? 0 : (int) Math.round((double) index * lastSeat / (shuffled.size() - 1));
            shuffled.get(index).setSeatIndex(seat);
        }

        for (GamePlayer player : session.players()) {
            RoleDefinition definition = roster.assignments().get(player.id());
            var abilities = new ArrayList<AbilityInstance>();
            for (String abilityId : definition.abilityIds()) {
                abilities.add(session.prepareAbilityInstance(player.id(), player.roleGeneration(),
                    player.abilities().size() + abilities.size(), session.content().ability(abilityId)));
            }
            GamePlayer.RoleMutation.initialize(player, new RoleInstance(definition), player.teamOverride(), abilities);
        }

        session.absentGoodRoles().initialize();

        for (GamePlayer player : session.players()) {
            player.role().definition().setupHook().initialSetup(session, player, player.role());
            if (player.role().definition().id().equals("groundskeeper")
                    && (session.slot(player).house() == null || session.slot(player).house().radius() <= 0))
                throw new IllegalArgumentException("Groundskeeper requires an assigned house region");
        }
        net.methanium.veiled.game.content.core.roles.state.GrantedInstigatorAbilities.refreshPermissions(session);
        session.lunaticObservations().initialize();
        session.lunaticObservations().presentOtherStartingInstigatorAsLunatic();
    }
}
