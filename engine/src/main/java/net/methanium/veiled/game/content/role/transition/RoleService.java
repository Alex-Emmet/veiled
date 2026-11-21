package net.methanium.veiled.game.content.role.transition;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.ArrayList;
import java.util.UUID;
import net.methanium.veiled.game.history.role.HistoricalIdentity;
import net.methanium.veiled.game.history.role.RoleChangeCauseRecord;
import net.methanium.veiled.game.history.role.SuccessionRecord;
import net.methanium.veiled.game.mechanics.action.effect.role.RoleTransformEffect;
import net.methanium.veiled.game.mechanics.event.GameEvent;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.history.role.RoleChangeRecord;

public final class RoleService {
    private final GameSession session;

    public RoleService(GameSession session) { this.session = session; }

    public net.methanium.veiled.game.mechanics.event.GameEvent.RoleChanged transform(UUID playerId, RoleDefinition newRole) {
        return transform(playerId, newRole, null);
    }

    public net.methanium.veiled.game.mechanics.event.GameEvent.RoleChanged transform(UUID playerId, RoleDefinition newRole,
            RoleDefinition selfAppearance) {
        var player = session.player(playerId);
        var acquisitions = session.roleAcquisitions();
        if (selfAppearance == null && acquisitions.supportsNaturalAcquisition(newRole.id())) {
            var plan = acquisitions.prepare(playerId, newRole, player.teamOverride() == null
                ? net.methanium.veiled.game.participant.admin.TeamPolicy.ROLE_DEFAULT : net.methanium.veiled.game.participant.admin.TeamPolicy.KEEP_EFFECTIVE, false);
            var committed = acquisitions.commit(plan);
            acquisitions.deliverInformation(plan);
            announce(playerId);
            return committed.event();
        }
        var lunaticObserver = newRole.id().equals("lunatic") ? session.playersBySeat().stream()
            .filter(candidate -> !candidate.id().equals(playerId) && candidate.role() != null
                && candidate.role().definition().archetype() == RoleArchetype.INSTIGATOR)
            .findFirst().orElseThrow(() -> new IllegalArgumentException("Lunatic transformation requires an assigned Instigator observer")) : null;
        String previous = player.role().definition().id();
        var abilities = new java.util.ArrayList<AbilityInstance>();
        for (String id : newRole.abilityIds()) abilities.add(session.prepareAbilityInstance(playerId,
            Math.incrementExact(player.roleGeneration()), abilities.size(), session.content().ability(id)));
        installPrepared(new PreparedRoleChange(playerId, player.roleGeneration(),
            new RoleInstance(player.role().startingDefinition(), newRole, newRole), abilities), player.teamOverride());
        if (selfAppearance != null && newRole.id().equals("lunatic")) session.selectedRoles().presentLunatic(player, selfAppearance.id());
        else newRole.setupHook().onTransformInto(session, player, player.role());
        if (lunaticObserver != null) session.lunaticObservations().bindDirect(session.lunaticObservations().start(player), lunaticObserver.id());
        finishPrepared(playerId, previous);
        announce(playerId);
        return new net.methanium.veiled.game.mechanics.event.GameEvent.RoleChanged(playerId, previous, newRole.id());
    }

    public GameEvent.RoleChanged transformWithHistory(RoleTransformEffect transform, SuccessionRecord.Source source,
            UUID abilityInstanceId) {
        var player = session.player(transform.target());
        var before = HistoricalIdentity.from(player);
        long beforeChange = session.ledger().latestFactId();
        var event = transform(player.id(), session.content().role(transform.newRoleId()));
        long causeId = 0;
        if (source instanceof SuccessionRecord.Ability ability) {
            causeId = session.ledger().recordFact(session.factContext(), new RoleChangeCauseRecord(
                session.round(), session.currentTick(), player.id(), transform.source(), abilityInstanceId,
                ability.id(), before.actualRoleId(), transform.newRoleId())).id();
        }
        if (transform.predecessor() != null) {
            var evidence = new ArrayList<Long>();
            boolean redirected = source instanceof SuccessionRecord.PotentialManRedirection;
            if (source instanceof SuccessionRecord.PotentialManRedirection redirection && redirection.redirectFactId() > 0)
                evidence.add(redirection.redirectFactId());
            for (var fact : session.ledger().timeline()) {
                if ((transform.triggeringDeath() != null && transform.triggeringDeath().equals(fact.value()))
                        || (transform.triggeringExecution() != null && transform.triggeringExecution().equals(fact.value()))
                        || (redirected && fact.id() > beforeChange && fact.value() instanceof RoleChangeRecord change
                            && change.player().equals(player.id()))) evidence.add(fact.id());
            }
            if (causeId > 0) evidence.add(causeId);
            session.ledger().causalFact(session.factContext(), new SuccessionRecord(source, transform.predecessor(),
                before, HistoricalIdentity.from(player), transform.triggeringDeath(), transform.triggeringExecution(), evidence));
        }
        return event;
    }

    private void announce(UUID playerId) {
        session.presentation().notice(playerId, new net.methanium.veiled.game.session.contract.MatchNotice(net.methanium.veiled.game.session.contract.MatchNotice.Kind.LIFE_EVENT, "feedback.veiled.role_changed", "", session.player(playerId).role().apparentDefinition().nameTranslationKey(), "life"));
    }

    public void installPrepared(PreparedRoleChange plan, Team teamOverride) {
        var player = session.player(plan.player());
        if (player.roleGeneration() != plan.expectedGeneration()) throw new IllegalStateException("Role generation changed");
        session.lunaticObservations().roleLeaving(player.id(), false);
        for (var ability : player.abilities()) session.actions().invalidateAbility(ability.instanceId());
        player.setRole(plan.role());
        player.nextRoleGeneration();
        player.setTeamOverride(teamOverride);
        player.abilities().clear();
        player.abilities().addAll(plan.abilities());
    }

    public net.methanium.veiled.game.history.RecordedFact<RoleChangeRecord> finishPrepared(UUID id, String previous) {
        session.selectedRoles().expireGrants();
        net.methanium.veiled.game.content.core.roles.state.GrantedInstigatorAbilities.refreshPermissions(session);
        session.selectedRoles().refreshIdentityKnowledge();
        return session.ledger().roleChanged(session.factContext(),
            new RoleChangeRecord(session.round(), id, previous, session.player(id).role().definition().id()));
    }
}
