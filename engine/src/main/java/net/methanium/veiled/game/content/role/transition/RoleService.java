package net.methanium.veiled.game.content.role.transition;

import java.util.ArrayList;
import java.util.UUID;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.transition.RoleAcquisitionService.AcquisitionRequest;
import net.methanium.veiled.game.content.role.transition.policy.AcquisitionDescriptor.Kind;
import net.methanium.veiled.game.history.role.HistoricalIdentity;
import net.methanium.veiled.game.history.role.RoleChangeCauseRecord;
import net.methanium.veiled.game.history.role.RoleChangeRecord;
import net.methanium.veiled.game.history.role.SuccessionRecord;
import net.methanium.veiled.game.mechanics.action.effect.role.RoleTransformEffect;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.admin.TeamPolicy;
import net.methanium.veiled.game.session.state.GameSession;

public final class RoleService {
    private final GameSession session;

    public RoleService(GameSession session) { this.session = session; }

    public GameEvent.RoleChanged transform(UUID playerId, RoleDefinition newRole) {
        return transform(playerId, newRole, null);
    }

    public GameEvent.RoleChanged transform(UUID playerId, RoleDefinition newRole, RoleDefinition selfAppearance) {
        session.host().requireOwnerThread();
        var player = session.player(playerId);
        var teamPolicy = player.teamOverride() == null ? TeamPolicy.ROLE_DEFAULT : TeamPolicy.KEEP_EFFECTIVE;
        var request = new AcquisitionRequest(selfAppearance == null ? Kind.NATURAL : Kind.APPARENT, teamPolicy, selfAppearance);
        var acquisitions = session.roleAcquisitions();
        var plan = acquisitions.prepare(playerId, newRole, request);
        var committed = acquisitions.commit(plan);
        acquisitions.deliverInformation(plan);
        announce(playerId);
        return committed.event();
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
            var matchingFacts = new java.util.TreeSet<Long>();
            if (transform.triggeringDeath() != null) session.ledger().facts(net.methanium.veiled.game.mechanics.death.model.DeathRecord.class)
                .stream().filter(fact -> transform.triggeringDeath().equals(fact.value())).forEach(fact -> matchingFacts.add(fact.id()));
            if (transform.triggeringExecution() != null) session.ledger().facts(net.methanium.veiled.game.history.life.ExecutionRecord.class)
                .stream().filter(fact -> transform.triggeringExecution().equals(fact.value())).forEach(fact -> matchingFacts.add(fact.id()));
            if (redirected) session.ledger().roleChangesFor(player.id()).stream()
                .filter(fact -> fact.id() > beforeChange).forEach(fact -> matchingFacts.add(fact.id()));
            evidence.addAll(matchingFacts);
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
        session.host().requireOwnerThread();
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
