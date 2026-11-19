package net.methanium.veiled.game.knowledge.information.grimoire;

import net.methanium.veiled.game.knowledge.information.publicmodel.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityContext;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.history.information.GrimoireOpportunityRecord;
import net.methanium.veiled.game.history.life.NightStatusApplicationRecord;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.mechanics.status.StatusFlag;
import net.methanium.veiled.game.mechanics.status.StatusInstance;

public final class GrimoireService {
    private record ProjectedMark(UUID target, UUID sourceAbilityInstanceId, GrimoireMark mark) {}

    private final GameSession session;

    public GrimoireService(GameSession session) { this.session = session; }

    public void captureNightOpportunities() {
        for (GamePlayer actor : session.playersBySeat()) {
            if (!actor.alive()) continue;
            for (AbilityInstance ability : actor.abilities()) {
                if (ability.nature() == net.methanium.veiled.game.mechanics.ability.definition.AbilityNature.APPARENT) continue;
                var definition = ability.definition();
                List<GrimoireMark> projections = GrimoireProjections.forAbility(definition.id());
                if (projections.isEmpty() || definition.actionWindow() != net.methanium.veiled.game.mechanics.ability.policy.ActionWindow.NIGHT
                        || !ability.hasUses()
                        || !definition.availabilityRule().available(
                            new AbilityAvailabilityContext(session, actor, ability, null))
                        || session.statuses().hasFlag(actor, StatusFlag.BLOCK_ACTIVE_ABILITIES)) continue;
                TargetSpec spec = definition.effectiveTargetSpec(new TargetSpecContext(session, actor, ability));
                List<AbilityTarget> targets = PlausibleTargetEnumerator.enumerate(session, actor, ability, spec);
                session.ledger().grimoireOpportunity(session.factContext(), new GrimoireOpportunityRecord(session.round(),
                    session.currentTick(), actor.id(), ability.instanceId(), definition.id(), projections,
                    targets, definition.choiceRequirement() == ChoiceRequirement.OPTIONAL));
            }
        }
    }

    public InformationValue snapshot() {
        return buildSnapshot(projectedTruth());
    }

    public List<InformationValue> plausibleSnapshots(InformationValue truth) {
        return plausibleSnapshots(truth, null);
    }

    public List<InformationValue> plausibleSnapshots(InformationValue truth, UUID observer) {
        LinkedHashSet<InformationValue> candidates = new LinkedHashSet<>();
        candidates.add(truth);
        addMarkAlternatives(candidates);
        if (observer != null) addRosterAlternatives(candidates, observer);
        return List.copyOf(candidates);
    }

    private void addMarkAlternatives(Set<InformationValue> candidates) {
        for (GrimoireOpportunityRecord opportunity :
                session.ledger().grimoireOpportunitiesTonight(session.round())) {
            if (opportunity.maySkip()) candidates.add(withOverride(opportunity, null));
            for (AbilityTarget target : opportunity.legalTargets()) {
                candidates.add(withOverride(opportunity, target));
            }
        }
    }

    private void addRosterAlternatives(Set<InformationValue> candidates, UUID observer) {
        Map<UUID, RoleDefinition> assignment = new LinkedHashMap<>();
        session.playersBySeat().forEach(player -> assignment.put(player.id(), player.role().definition()));
        for (var player : session.playersBySeat()) {
            if (player.id().equals(observer) || !player.alive()) continue;
            var actual = player.role().definition();
            for (String roleId : session.possibleRoleIds().stream().sorted().toList()) {
                if (roleId.equals(actual.id())) continue;
                assignment.put(player.id(), session.content().role(roleId));
                if (plausibleToObserver(observer, assignment) && preservesProjectedActions(assignment)) {
                    candidates.add(buildSnapshot(projectedTruth(), assignment));
                }
            }
            assignment.put(player.id(), actual);
        }
        var players = session.playersBySeat().stream().filter(GamePlayer::alive)
            .filter(player -> !player.id().equals(observer)).toList();
        for (int first = 0; first < players.size(); first++) for (int second = first + 1; second < players.size(); second++) {
            var left = players.get(first);
            var right = players.get(second);
            assignment.put(left.id(), right.role().definition());
            assignment.put(right.id(), left.role().definition());
            if (plausibleToObserver(observer, assignment) && preservesProjectedActions(assignment)) {
                candidates.add(buildSnapshot(projectedTruth(), assignment));
            }
            assignment.put(left.id(), left.role().definition());
            assignment.put(right.id(), right.role().definition());
        }
    }

    private boolean plausibleToObserver(UUID observer, Map<UUID, RoleDefinition> assignment) {
        var world = new PublicWorldQuery(session, observer);
        assignment.forEach((player, role) -> world.role(player, candidate -> candidate.id().equals(role.id())));
        return world.possible();
    }

    private Set<String> projectedAbilityIds(java.util.Collection<RoleDefinition> roles) {
        return roles.stream().flatMap(role -> role.abilityIds().stream())
            .filter(id -> !GrimoireProjections.forAbility(id).isEmpty()).collect(java.util.stream.Collectors.toSet());
    }

    private Set<String> mechanicalAbilityIds(RoleDefinition role) {
        return role.abilityIds().stream().filter(id -> session.content().ability(id).dysfunctionPolicy()
            == net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.NO_EFFECT)
            .filter(id -> session.round() > 0 || session.content().ability(id).availabilityRule()
                != net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability.NOT_FIRST_NIGHT)
            .collect(java.util.stream.Collectors.toSet());
    }

    /** Reuse marks only when their source actors and visible opportunities still exist in the displayed roster. */
    private boolean preservesProjectedActions(Map<UUID, RoleDefinition> assignment) {
        var currentRoles = session.playersBySeat().stream().map(player -> player.role().definition()).toList();
        if (!projectedAbilityIds(assignment.values()).equals(projectedAbilityIds(currentRoles))) return false;
        for (var opportunity : session.ledger().grimoireOpportunitiesTonight(session.round())) {
            if (!assignment.get(opportunity.actor()).abilityIds().contains(opportunity.abilityId())) return false;
        }
        for (var player : session.playersBySeat()) {
            var candidate = assignment.get(player.id());
            // Some conditional poison sources have no target projection. Do not introduce or remove their actions either.
            if (!mechanicalAbilityIds(candidate).equals(mechanicalAbilityIds(player.role().definition()))) return false;
            // Keeping visible source actors fixed also preserves role-dependent target rules and availability.
            if (session.round() > 0 && !projectedAbilityIds(List.of(player.role().definition())).isEmpty()
                    && !candidate.id().equals(player.role().definition().id())) return false;
            for (var target : session.playersBySeat()) {
                for (var status : target.statuses()) {
                    if (status.definition().grimoireVisible() && status.source() != null
                            && player.id().equals(status.source().actor())
                            && !candidate.id().equals(player.role().definition().id())) return false;
                }
            }
        }
        return true;
    }

    private List<ProjectedMark> projectedTruth() {
        List<ProjectedMark> marks = new ArrayList<>(statusMarks());
        for (var badge : GrimoireBadgeProjection.capture(session)) {
            marks.add(new ProjectedMark(badge.player(), badge.sourceAbilityInstanceId(), GrimoireMark.badge(badge.badgeId())));
        }
        session.ledger().protectionsTonight(session.round()).forEach(record ->
            marks.add(new ProjectedMark(record.target(), record.abilityInstanceId(),
                GrimoireMark.protectedPlayer())));
        session.ledger().lethalAttemptsTonight(session.round()).stream()
            .filter(record -> record.sourceTeam() == Team.BAD)
            .forEach(record -> marks.add(new ProjectedMark(record.target(), record.abilityInstanceId(),
                GrimoireMark.murderTarget())));
        return List.copyOf(marks);
    }

    private List<ProjectedMark> statusMarks() {
        List<ProjectedMark> result = new ArrayList<>();
        List<NightStatusApplicationRecord> tonight =
            session.ledger().statusApplicationsTonight(session.round());
        for (GamePlayer player : session.playersBySeat()) {
            for (StatusInstance status : player.statuses()) {
                if (!status.definition().grimoireVisible()) continue;
                UUID source = tonight.stream()
                    .filter(record -> record.target().equals(player.id()))
                    .filter(record -> record.statusId().equals(status.definition().id()))
                    .reduce((first, second) -> second)
                    .map(NightStatusApplicationRecord::abilityInstanceId).orElse(null);
                result.add(new ProjectedMark(player.id(), source,
                    GrimoireMark.status(status.definition().id())));
            }
        }
        return result;
    }

    private InformationValue withOverride(GrimoireOpportunityRecord opportunity, AbilityTarget target) {
        List<ProjectedMark> marks = new ArrayList<>(projectedTruth());
        marks.removeIf(mark -> opportunity.abilityInstanceId().equals(mark.sourceAbilityInstanceId()));
        if (target != null) {
            for (GrimoireMark projection : opportunity.projections()) {
                var players = projection.type() == GrimoireMarkType.BADGE
                    ? GrimoireBadgeProjection.targets(session, opportunity.abilityId(), target) : target.explicitPlayers();
                for (UUID player : players) {
                    marks.add(new ProjectedMark(player, opportunity.abilityInstanceId(), projection));
                }
            }
        }
        return buildSnapshot(marks);
    }

    private InformationValue buildSnapshot(List<ProjectedMark> projected) {
        return buildSnapshot(projected, Map.of());
    }

    private InformationValue buildSnapshot(List<ProjectedMark> projected, Map<UUID, RoleDefinition> roles) {
        List<GrimoireEntry> entries = session.playersBySeat().stream().map(player -> {
            var role = roles.getOrDefault(player.id(), player.role().definition());
            List<GrimoireMark> marks = projected.stream().filter(mark -> mark.target().equals(player.id()))
                .map(ProjectedMark::mark).toList();
            return new GrimoireEntry(player.id(), role.id(), (roles.containsKey(player.id()) ? role.team() : player.effectiveTeam()).name(),
                role.archetype().name(), player.alive(), marks);
        }).toList();
        return InformationValue.grimoire(entries);
    }

}
