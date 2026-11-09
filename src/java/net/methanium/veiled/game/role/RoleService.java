package net.methanium.veiled.game.role;

import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.history.RoleChangeRecord;

public final class RoleService {
    private final GameSession session;

    public RoleService(GameSession session) { this.session = session; }

    public net.methanium.veiled.game.event.GameEvent.RoleChanged transform(UUID playerId, RoleDefinition newRole) {
        return transform(playerId, newRole, null);
    }

    public net.methanium.veiled.game.event.GameEvent.RoleChanged transform(UUID playerId, RoleDefinition newRole,
            RoleDefinition selfAppearance) {
        var player = session.player(playerId);
        var lunaticObserver = newRole.id().equals("lunatic") ? session.playersBySeat().stream()
            .filter(candidate -> !candidate.id().equals(playerId) && candidate.role() != null
                && candidate.role().definition().archetype() == RoleArchetype.INSTIGATOR)
            .findFirst().orElseThrow(() -> new IllegalArgumentException("Lunatic transformation requires an assigned Instigator observer")) : null;
        session.lunaticObservations().roleLeaving(playerId, false);
        for (AbilityInstance ability : player.abilities()) session.actions().invalidateAbility(ability.instanceId());
        String previous = player.role().definition().id();
        player.role().setCurrentDefinition(newRole);
        player.role().setFunctionalDefinition(null);
        player.role().setApparentDefinition(newRole);
        player.role().memory().clear();
        player.nextRoleGeneration();
        player.abilities().clear();
        // Committed effects belong to match state and survive role changes.
        for (String abilityId : newRole.abilityIds()) player.abilities().add(
            session.newAbilityInstance(player, session.content().ability(abilityId)));
        if (selfAppearance != null && newRole.id().equals("lunatic")) session.selectedRoles().presentLunatic(player, selfAppearance.id());
        else newRole.setupHook().onTransformInto(session, player, player.role());
        if (lunaticObserver != null) session.lunaticObservations().bindDirect(session.lunaticObservations().start(player), lunaticObserver.id());
        session.selectedRoles().expireGrants();
        net.methanium.veiled.game.core.CoreProposedCommitments.refreshPermissions(session);
        session.selectedRoles().refreshIdentityKnowledge();
        session.ledger().roleChanged(session.factContext(), new RoleChangeRecord(session.round(), playerId, previous, newRole.id()));
        session.presentation().splash(playerId, "feedback.veiled.role_changed", "", player.role().apparentDefinition().nameTranslationKey(),
            net.methanium.veiled.network.notice.UiNoticePriority.LIFE_EVENT, "life");
        return new net.methanium.veiled.game.event.GameEvent.RoleChanged(playerId, previous, newRole.id());
    }
}
