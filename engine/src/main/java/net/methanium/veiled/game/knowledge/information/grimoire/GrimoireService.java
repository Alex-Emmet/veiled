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
import net.methanium.veiled.game.knowledge.information.domain.DomainInputs;
import net.methanium.veiled.game.knowledge.information.domain.WorldRecipeInputs;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

public final class GrimoireService {
    private record ProjectedMark(UUID target, UUID sourceAbilityInstanceId, GrimoireMark mark) {}

    private final GameSession session;

    public GrimoireService(GameSession session) { this.session = session; }

    public void captureNightOpportunities() {
        for (var opportunity : beginCaptureNightOpportunities().finish()) {
            session.ledger().grimoireOpportunity(session.factContext(), opportunity);
        }
    }

    // Captures eligibility now; the returned work budgets target enumeration and records no facts itself.
    public ExactWork<List<GrimoireOpportunityRecord>> beginCaptureNightOpportunities() {
        record Input(GamePlayer actor, AbilityInstance ability, TargetSpec spec, List<GrimoireMark> projections, boolean maySkip) {}
        int round = session.round();
        long tick = session.currentTick();
        List<Input> inputs = new ArrayList<>();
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
                inputs.add(new Input(actor, ability, spec, List.copyOf(projections),
                    definition.choiceRequirement() == ChoiceRequirement.OPTIONAL));
            }
        }
        return ExactWork.sequence(inputs, input -> PlausibleTargetEnumerator.beginEnumeration(
            session, input.actor(), input.ability(), input.spec()).map(targets -> new GrimoireOpportunityRecord(round, tick,
                input.actor().id(), input.ability().instanceId(), input.ability().definition().id(), input.projections(),
                targets, input.maySkip())));
    }

    public InformationValue snapshot() {
        return buildSnapshot(projectedTruth());
    }

    public List<InformationValue> plausibleSnapshots(InformationValue truth) {
        return plausibleSnapshots(truth, null);
    }

    public List<InformationValue> plausibleSnapshots(InformationValue truth, UUID observer) {
        if (observer != null) return beginPlausibleCapture(truth, observer).finish().enumerate();
        LinkedHashSet<InformationValue> candidates = new LinkedHashSet<>();
        candidates.add(truth);
        candidates.addAll(beginMarkAlternatives(projectedTruth()).finish());
        return List.copyOf(candidates);
    }

    private record Seat(UUID player, String role, boolean alive) {}

    // Immutable roster-alternative recipe; it never calls back into the live service.
    private record Alternatives(UUID observer, InformationValue truth, List<InformationValue> markAlternatives,
            List<Seat> seats, List<String> possibleRoles, List<ProjectedMark> projected,
            List<GrimoireOpportunityRecord> opportunities, Set<UUID> fixedPlayers, int round)
            implements WorldRecipeInputs.Recipe {
        private Alternatives {
            markAlternatives = List.copyOf(markAlternatives);
            seats = List.copyOf(seats);
            possibleRoles = List.copyOf(possibleRoles);
            projected = List.copyOf(projected);
            opportunities = List.copyOf(opportunities);
            fixedPlayers = Set.copyOf(fixedPlayers);
        }

        @Override
        public ExactWork<List<InformationValue>> beginEnumeration(PublicWorldQuery.Inputs world) {
            var actual = new LinkedHashMap<UUID, String>();
            seats.forEach(seat -> actual.put(seat.player(), seat.role()));
            var living = seats.stream().filter(Seat::alive).filter(seat -> !seat.player().equals(observer)).toList();
            var replacements = living.stream().flatMap(seat -> possibleRoles.stream()
                .filter(role -> !role.equals(seat.role())).map(role -> {
                    var assignment = new LinkedHashMap<>(actual);
                    assignment.put(seat.player(), role);
                    return java.util.Collections.unmodifiableMap(assignment);
                }));
            var swaps = java.util.stream.IntStream.range(0, living.size()).boxed().flatMap(first ->
                java.util.stream.IntStream.range(first + 1, living.size()).mapToObj(second -> {
                    var left = living.get(first);
                    var right = living.get(second);
                    var assignment = new LinkedHashMap<>(actual);
                    assignment.put(left.player(), right.role());
                    assignment.put(right.player(), left.role());
                    return java.util.Collections.unmodifiableMap(assignment);
                }));
            var assignments = java.util.stream.Stream.concat(replacements, swaps).iterator();
            return DomainSearch.filter(assignments, assignment -> {
                if (!preservesProjectedActions(world.content(), assignment)) return ExactWork.completed(false);
                var query = new PublicWorldQuery(world);
                assignment.forEach((player, role) -> query.role(player, candidate -> candidate.id().equals(role)));
                return query.beginWork();
            }, assignment -> snapshot(world.content(), assignment)).map(roster -> {
                LinkedHashSet<InformationValue> candidates = new LinkedHashSet<>();
                candidates.add(truth);
                candidates.addAll(markAlternatives);
                candidates.addAll(roster);
                return List.copyOf(candidates);
            });
        }

        private InformationValue snapshot(net.methanium.veiled.game.content.ContentCatalog content, Map<UUID, String> assignment) {
            return InformationValue.grimoire(seats.stream().map(seat -> {
                var role = content.role(assignment.get(seat.player()));
                return new GrimoireEntry(seat.player(), role.id(), role.team().name(), role.archetype().name(), seat.alive(),
                    projected.stream().filter(mark -> mark.target().equals(seat.player())).map(ProjectedMark::mark).toList());
            }).toList());
        }

        /** Reuse marks only when their source actors and visible opportunities still exist in the displayed roster. */
        private boolean preservesProjectedActions(net.methanium.veiled.game.content.ContentCatalog content, Map<UUID, String> assignment) {
            var candidateRoles = assignment.values().stream().map(content::role).toList();
            var currentRoles = seats.stream().map(seat -> content.role(seat.role())).toList();
            if (!projectedAbilityIds(candidateRoles).equals(projectedAbilityIds(currentRoles))) return false;
            for (var opportunity : opportunities) {
                if (!content.role(assignment.get(opportunity.actor())).abilityIds().contains(opportunity.abilityId())) return false;
            }
            for (var seat : seats) {
                String candidate = assignment.get(seat.player());
                if (candidate.equals(seat.role())) continue;
                // Some conditional poison sources have no target projection. Do not introduce or remove their actions either.
                if (!mechanicalAbilityIds(content, content.role(candidate)).equals(mechanicalAbilityIds(content, content.role(seat.role()))))
                    return false;
                // Keeping visible source actors fixed also preserves role-dependent target rules and availability.
                if (fixedPlayers.contains(seat.player())) return false;
            }
            return true;
        }

        private Set<String> mechanicalAbilityIds(net.methanium.veiled.game.content.ContentCatalog content, RoleDefinition role) {
            return role.abilityIds().stream().filter(id -> content.ability(id).dysfunctionPolicy()
                    == net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.NO_EFFECT)
                .filter(id -> round > 0 || content.ability(id).availabilityRule()
                    != net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability.NOT_FIRST_NIGHT)
                .collect(java.util.stream.Collectors.toSet());
        }
    }

    private static Set<String> projectedAbilityIds(java.util.Collection<RoleDefinition> roles) {
        return roles.stream().flatMap(role -> role.abilityIds().stream())
            .filter(id -> !GrimoireProjections.forAbility(id).isEmpty()).collect(java.util.stream.Collectors.toSet());
    }

    // Freezes actor identities, marks and opportunities now; the public-world search runs under the caller's budget.
    public ExactWork<DomainInputs> beginPlausibleCapture(InformationValue truth, UUID observer) {
        var projected = projectedTruth();
        var seats = session.playersBySeat().stream().map(player -> new Seat(player.id(), player.role().definition().id(),
            player.alive())).toList();
        var opportunities = session.ledger().grimoireOpportunitiesTonight(session.round());
        var fixed = new java.util.HashSet<UUID>();
        for (var player : session.playersBySeat()) {
            if (session.round() > 0 && !projectedAbilityIds(List.of(player.role().definition())).isEmpty()) fixed.add(player.id());
            for (var target : session.playersBySeat()) for (var status : target.statuses()) {
                if (status.definition().grimoireVisible() && status.source() != null && player.id().equals(status.source().actor()))
                    fixed.add(player.id());
            }
        }
        var roles = session.possibleRoleIds().stream().sorted().toList();
        int round = session.round();
        var marks = beginMarkAlternatives(projected);
        return PublicWorldQuery.beginCapture(session, observer, Set.of()).then(world -> marks.map(alternatives ->
            new WorldRecipeInputs(world, new Alternatives(observer, truth, alternatives, seats, roles, projected,
                opportunities, fixed, round))));
    }

    // Mark overrides in opportunity and target order, one budgeted operation per alternative.
    private ExactWork<List<InformationValue>> beginMarkAlternatives(List<ProjectedMark> projected) {
        record Override(GrimoireOpportunityRecord opportunity, AbilityTarget target) {}
        var overrides = new ArrayList<Override>();
        for (var opportunity : session.ledger().grimoireOpportunitiesTonight(session.round())) {
            if (opportunity.maySkip()) overrides.add(new Override(opportunity, null));
            opportunity.legalTargets().forEach(target -> overrides.add(new Override(opportunity, target)));
        }
        return DomainSearch.filter(overrides.iterator(), override -> ExactWork.completed(true),
            override -> withOverride(projected, override.opportunity(), override.target()));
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

    private InformationValue withOverride(List<ProjectedMark> projected, GrimoireOpportunityRecord opportunity, AbilityTarget target) {
        List<ProjectedMark> marks = new ArrayList<>(projected);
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
        List<GrimoireEntry> entries = session.playersBySeat().stream().map(player -> {
            var role = player.role().definition();
            List<GrimoireMark> marks = projected.stream().filter(mark -> mark.target().equals(player.id()))
                .map(ProjectedMark::mark).toList();
            return new GrimoireEntry(player.id(), role.id(), player.effectiveTeam().name(),
                role.archetype().name(), player.alive(), marks);
        }).toList();
        return InformationValue.grimoire(entries);
    }

}
