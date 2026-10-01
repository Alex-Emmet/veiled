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
        var shuffled = new ArrayList<>(session.random(net.methanium.veiled.game.RandomDomain.SETUP_INFORMATION)
            .shuffled(session.playersBySeat()));
        for (int index = 0; index < shuffled.size(); index++) shuffled.get(index).setSeatIndex(index);

        for (GamePlayer player : session.players()) {
            RoleDefinition definition = roster.assignments().get(player.id());
            player.setRole(new RoleInstance(definition));
            for (String abilityId : definition.abilityIds()) {
                player.abilities().add(session.newAbilityInstance(player, session.content().ability(abilityId)));
            }
        }

        for (GamePlayer player : session.players()) {
            player.role().definition().setupHook().initialSetup(session, player, player.role());
        }
    }
}
