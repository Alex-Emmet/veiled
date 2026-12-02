package net.methanium.veiled.game.content.core.abilities.policy;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.CoreStatuses;

import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.action.resolution.EffectProvenance;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.content.role.definition.RoleFamilies;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.participant.player.GamePlayer.RoleMutation;

public final class GoonRecruitment {
    private GoonRecruitment() {}
    public record GoonRecruited(UUID goon, UUID actor, Team team, int round) implements net.methanium.veiled.game.history.HistoryFact {}

    public static void locked(GameSession session, UUID actorId, UUID abilityInstance, String abilityId,
            AbilityTrigger trigger, AbilityTarget target) {
        if (trigger != AbilityTrigger.ACTIVE_NIGHT || target == null) return;
        var actor = session.player(actorId);
        if (actor.abilities().stream().anyMatch(ability -> ability.instanceId().equals(abilityInstance)
                && ability.nature() == net.methanium.veiled.game.mechanics.ability.definition.AbilityNature.APPARENT)) return;
        for (UUID id : target.explicitPlayers()) {
            var goon = session.player(id);
            if (id.equals(actorId) || !goon.alive() || !RoleFamilies.GOON.contains(goon.role().definition().id())) continue;
            if (session.statuses().hasFlag(goon, net.methanium.veiled.game.mechanics.status.StatusFlag.DUD_ABILITIES)) continue;
            boolean recruited = session.ledger().timeline().stream().map(fact -> fact.value())
                .anyMatch(fact -> fact instanceof GoonRecruited recruitment && recruitment.goon().equals(id));
            if (recruited) continue;
            Team team = actor.effectiveTeam();
            if (team == Team.NEUTRAL) RoleMutation.changeTeam(goon, team);
            else session.selectedRoles().changeTeam(new net.methanium.veiled.game.mechanics.action.effect.role.TeamChangeEffect(actorId, id, team, "goon"));
            session.ledger().causalFact(session.factContext(), new GoonRecruited(id, actorId, team, session.round()));
            session.statuses().apply(new StatusApplication(id, actorId, CoreStatuses.POISONED, 1,
                new net.methanium.veiled.game.mechanics.status.StatusLifetime.EndOfDay(session.round() + 1)),
                new EffectProvenance(id, abilityInstance, "goon_recruit"));
            goon.knowledge().add(new KnowledgeEntry(ObservationType.CUSTOM, InformationSubject.none(),
                InformationValue.team(team.name()), "goon_allegiance", session.round(), session.phase()));
            session.views().publishAll();
        }
    }
}
