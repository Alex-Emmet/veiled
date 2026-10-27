package net.methanium.veiled.game.role;

import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.history.RoleChangeRecord;

public final class RoleService {
    private final GameSession session;

    public RoleService(GameSession session) { this.session = session; }

    public net.methanium.veiled.game.event.GameEvent.RoleChanged transform(UUID playerId, RoleDefinition newRole) {
        var player = session.player(playerId);
        for (AbilityInstance ability : player.abilities()) session.actions().invalidateAbility(ability.instanceId());
        String previous = player.role().definition().id();
        player.role().setCurrentDefinition(newRole);
        player.role().setFunctionalDefinition(null);
        player.setTeamOverride(null);
        if (RoleFamilies.GOON.contains(newRole.id())) session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(net.methanium.veiled.game.core.CoreProposedSelectionRules.GoonRecruited.class::isInstance)
            .map(net.methanium.veiled.game.core.CoreProposedSelectionRules.GoonRecruited.class::cast)
            .filter(recruited -> recruited.goon().equals(player.id())).findFirst().ifPresent(recruited -> player.setTeamOverride(recruited.team()));
        player.role().setApparentDefinition(newRole);
        player.role().memory().clear();
        player.nextRoleGeneration();
        player.abilities().clear();
        // Committed effects belong to match state and survive role changes.
        for (String abilityId : newRole.abilityIds()) player.abilities().add(
            session.newAbilityInstance(player, session.content().ability(abilityId)));
        newRole.setupHook().onTransformInto(session, player, player.role());
        net.methanium.veiled.game.core.CoreProposedCommitments.refreshPermissions(session);
        session.ledger().roleChanged(session.factContext(), new RoleChangeRecord(session.round(), playerId, previous, newRole.id()));
        session.presentation().splash(playerId, "feedback.veiled.role_changed", "", newRole.nameTranslationKey(),
            net.methanium.veiled.network.notice.UiNoticePriority.LIFE_EVENT, "life");
        return new net.methanium.veiled.game.event.GameEvent.RoleChanged(playerId, previous, newRole.id());
    }
}
