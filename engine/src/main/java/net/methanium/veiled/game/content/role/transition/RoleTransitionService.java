package net.methanium.veiled.game.content.role.transition;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.history.role.HistoricalIdentity;
import net.methanium.veiled.game.history.role.PairedRoleTransitionRecord;
import net.methanium.veiled.game.history.role.RoleChangeCauseRecord;
import net.methanium.veiled.game.history.role.RoleChangeRecord;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

import net.methanium.veiled.game.mechanics.action.effect.role.PairedRoleTransformEffect;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;

import java.util.*;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.*;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.*;
import net.methanium.veiled.game.knowledge.information.lunatic.DecisionOrigin;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.apparent.ApparentRoleProfiles;

/** Prepares both replacement identities before changing either participant. */
public final class RoleTransitionService {
    private final GameSession session;
    private final Set<PairedRoleTransformEffect> committed = new HashSet<>();
    public RoleTransitionService(GameSession session) { this.session = session; }

    private PreparedRoleChange prepare(GamePlayer player, RoleDefinition destination, RoleDefinition appearance, boolean apparent) {
        var definitions = apparent ? ApparentRoleProfiles.definitions(session, appearance.id())
            : destination.abilityIds().stream().map(session.content()::ability).toList();
        var abilities = new ArrayList<AbilityInstance>();
        for (var definition : definitions) {
            var instance = session.prepareAbilityInstance(player.id(), player.roleGeneration() + 1, abilities.size(), definition);
            if (apparent) instance.setNature(AbilityNature.APPARENT);
            abilities.add(instance);
        }
        return new PreparedRoleChange(player.id(), player.roleGeneration(),
            new RoleInstance(player.role().startingDefinition(), destination, appearance), abilities);
    }

    public void snakeCharm(PairedRoleTransformEffect effect, List<GameEvent> events) {
        var charmer = session.player(effect.first());
        var former = session.player(effect.second());
        if (committed.contains(effect) || charmer.id().equals(former.id()) || !charmer.alive() || !former.alive()
                || charmer.roleGeneration() != effect.firstGeneration() || former.roleGeneration() != effect.secondGeneration()
                || !charmer.role().definition().id().equals(effect.expectedFirstRole())
                || charmer.abilities().stream().noneMatch(ability -> ability.definition().id().equals("snake_charmer_choose")
                    && ability.nature() == AbilityNature.MECHANICAL && ability.roleGeneration() == charmer.roleGeneration())
                || !effect.secondRoleId().equals("lunatic")
                || !effect.firstRoleId().equals(effect.expectedSecondRole())
                || !former.role().definition().id().equals(effect.expectedSecondRole())
                || former.role().definition().archetype() != RoleArchetype.INSTIGATOR) return;
        var charmerBefore = HistoricalIdentity.from(charmer);
        var formerBefore = HistoricalIdentity.from(former);
        var appearance = former.role().definition();
        var preservedState = session.apparentRoles().capture(former);
        var hydra = appearance.id().equals("hydra") ? session.collectiveNightActions().lockedHydra().orElse(null) : null;
        var charmAbility = charmer.abilities().stream().filter(value -> value.definition().id().equals("snake_charmer_choose"))
            .findFirst().orElseThrow().instanceId();
        var acquired = prepare(charmer, appearance, appearance, false);
        var concealed = prepare(former, session.content().role("lunatic"), appearance, true);
        // Capture only owned input. An incoming observation is never an outgoing choice.
        var choices = new ArrayList<>(former.abilities().stream().filter(ability -> ability.definition().actionWindow() == ActionWindow.NIGHT)
            .map(ability -> new OwnChoice(ability.definition().id(), session.actions().nightDecisionState(former, ability),
                session.actions().selectedTarget(former.id(), ability.instanceId()), ability.usesRemaining())).toList());
        if (hydra != null) {
            var ballot = session.collectiveNightActions().viewsFor(former.id()).stream().findFirst().orElseThrow();
            choices.add(new OwnChoice("hydra_consensus", ballot.state(), ballot.target(), 1));
        }
        for (var choice : choices) if (concealed.abilities().stream().noneMatch(value -> value.definition().id().equals(choice.slot())))
            throw new IllegalArgumentException("Unsupported apparent action slot " + choice.slot());
        var charmerClaims = prepareCharmerClaims(charmer, appearance);
        session.views().mutate(() -> {
            if (charmerClaims != null) session.absentGoodRoles().commit(charmerClaims);
            session.lunaticObservations().roleLeaving(charmer.id(), false);
            session.lunaticObservations().retireIncomingForAcquisition(charmer.id());
            session.lunaticObservations().roleLeaving(former.id(), true);
            install(acquired);
            install(concealed);
            session.apparentRoles().install(former.id(), preservedState);
            if (appearance.id().equals("hydra")) {
                session.memory().set(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.HYDRA_ACTIVE_HOLDER, charmer.id());
                session.collectiveNightActions().retireHolder(former.id());
            }
            if (appearance.id().equals("plaguebearer")) charmer.role().memory().set(
                net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.PLAGUE_START_ROUND,
                net.methanium.veiled.game.content.core.abilities.policy.PlagueSchedule.firstAvailableNightRound(session));
            var episode = session.lunaticObservations().start(former);
            session.lunaticObservations().bindDirect(episode, charmer.id());
            for (var choice : choices) {
                var ability = former.abilities().stream().filter(value -> value.definition().id().equals(choice.slot())).findFirst().orElseThrow();
                ability.setUsesRemaining(choice.uses());
                session.actions().installApparentDecision(former, ability, choice.state(), choice.target());
                session.lunaticObservations().accepted(former, ability, choice.state(), choice.target(),
                    session.actions().nightSelectionLocked(former.id()), DecisionOrigin.CONVERSION);
                if (session.actions().nightSelectionLocked(former.id())) session.apparentRoles().committed(former, ability, choice.state(), choice.target());
            }
            net.methanium.veiled.game.content.core.roles.state.GrantedInstigatorAbilities.refreshPermissions(session);
            session.views().refreshActionBindings(Set.of(charmer.id(), former.id()));
            session.lunaticObservations().refreshIdentities();
            if (charmerClaims != null)
                charmerClaims.bundles().values().forEach(session.absentGoodRoles()::deliverPrimary);
            if (hydra != null) session.nightContinuations().requestHydra(charmer.id(), charmer.roleGeneration(), hydra);
            else session.nightContinuations().request(charmer.id(), charmer.roleGeneration());
            committed.add(effect);
            var changeFactIds = new ArrayList<Long>();
            for (var plan : List.of(acquired, concealed)) {
                String previous = plan == acquired ? charmerBefore.actualRoleId() : appearance.id();
                session.ledger().roleChanged(session.factContext(), new RoleChangeRecord(session.round(), plan.player(), previous, plan.role().definition().id()));
                changeFactIds.add(session.ledger().recordFact(session.factContext(), new RoleChangeCauseRecord(session.round(), session.currentTick(), plan.player(),
                    charmer.id(), charmAbility, "snake_charmer_choose", previous, plan.role().definition().id())).id());
                events.add(new GameEvent.RoleChanged(plan.player(), previous, plan.role().definition().id()));
            }
            session.ledger().causalFact(session.factContext(), new PairedRoleTransitionRecord(UUID.randomUUID(),
                "snake_charmer_choose", charmerBefore, HistoricalIdentity.from(charmer), formerBefore,
                HistoricalIdentity.from(former), changeFactIds));
            session.views().publishAll();
            session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.content.core.roles.state.SelectedRoleState.PairedTransformation(effect));
        });
        session.presentation().notice(charmer.id(), new net.methanium.veiled.game.session.contract.MatchNotice(net.methanium.veiled.game.session.contract.MatchNotice.Kind.LIFE_EVENT, "feedback.veiled.role_changed", "", appearance.nameTranslationKey(), "life"));
    }

    private PreparedReservations prepareCharmerClaims(GamePlayer charmer, RoleDefinition appearance) {
        try {
            return session.absentGoodRoles().prepareAcquisition(charmer.id(), "charmed:" + charmer.roleGeneration(),
                appearance, appearance, false, true, false,
                session.random(net.methanium.veiled.game.session.random.RandomDomain.ABSENT_ROLE_ALLOCATION));
        } catch (RoleAcquisitionService.AcquisitionRejected unavailable) {
            return null;
        }
    }

    private record OwnChoice(String slot, NightDecisionState state, AbilityTarget target, int uses) {}

    private void install(PreparedRoleChange plan) {
        var player = session.player(plan.player());
        player.setRole(plan.role());
        player.nextRoleGeneration();
        player.setTeamOverride(null);
        player.abilities().clear();
        player.abilities().addAll(plan.abilities());
    }
}
