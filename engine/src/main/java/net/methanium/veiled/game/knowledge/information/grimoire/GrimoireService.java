package net.methanium.veiled.game.knowledge.information.grimoire;

import net.methanium.veiled.game.knowledge.information.publicmodel.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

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
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.mechanics.status.StatusFlag;
import net.methanium.veiled.game.mechanics.status.StatusInstance;
import net.methanium.veiled.game.knowledge.information.domain.DomainInputs;
import net.methanium.veiled.game.knowledge.information.domain.InformationCandidateStore;
import net.methanium.veiled.game.knowledge.information.domain.PreparedCandidatePages;
import net.methanium.veiled.game.knowledge.information.domain.WorldRecipeInputs;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.knowledge.information.search.PlayerCombinations;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.SegmentedList;

public final class GrimoireService {
    private record ProjectedMark(UUID target, UUID sourceAbilityInstanceId, GrimoireMark mark) {}

    private final GameSession session;

    public GrimoireService(GameSession session) { this.session = session; }

    public void captureNightOpportunities() {
        for (var opportunity : beginCaptureNightOpportunities().finishBlocking()) {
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
        if (observer != null) return beginPlausibleCapture(truth, observer).finishBlocking().enumerate();
        LinkedHashSet<InformationValue> candidates = new LinkedHashSet<>();
        candidates.add(truth);
        var marks = captureMarkInputs();
        marks.beginVisit(session.content(), entries -> {
            candidates.add(InformationValue.grimoire(marks.seats().stream().map(entries).toList()));
            return ExactWork.completed(null);
        }).finishBlocking();
        return List.copyOf(candidates);
    }

    private record Seat(UUID player, String role, boolean alive, Team effectiveTeam) {}

    private record MarkInputs(List<Seat> seats, Map<UUID, Integer> positions,
            Map<UUID, List<ProjectedMark>> projected, List<GrimoireOpportunityRecord> opportunities) {
        ExactWork<Void> beginVisit(ContentCatalog content,
                Function<Function<Seat, GrimoireEntry>, ExactWork<Void>> visitor) {
            return DomainSearch.visit(opportunities.iterator(), opportunity -> {
                var skip = opportunity.maySkip()
                    ? visitor.apply(override(content, opportunity, null)) : ExactWork.<Void>completed(null);
                return skip.then(ignored -> DomainSearch.visit(opportunity.legalTargets().iterator(),
                    target -> visitor.apply(override(content, opportunity, target))));
            });
        }

        private Function<Seat, GrimoireEntry> override(ContentCatalog content,
                GrimoireOpportunityRecord opportunity, AbilityTarget target) {
            var targets = target == null ? List.<UUID>of() : target.explicitPlayers();
            boolean cartographer = opportunity.abilityId().equals("cartographer_info") && targets.size() == 2;
            int start = cartographer ? positions.get(targets.getFirst()) : 0;
            int distance = cartographer ? clockwiseDistance(start, positions.get(targets.getLast())) : 0;
            return seat -> {
                var marks = new ArrayList<GrimoireMark>();
                for (var mark : projected.getOrDefault(seat.player(), List.of())) {
                    if (!opportunity.abilityInstanceId().equals(mark.sourceAbilityInstanceId())) marks.add(mark.mark());
                }
                for (var projection : opportunity.projections()) {
                    if (projection.type() == GrimoireMarkType.BADGE && opportunity.abilityId().equals("cartographer_info")) {
                        int offset = clockwiseDistance(start, positions.get(seat.player()));
                        if (cartographer && seat.alive() && offset > 0 && offset < distance) marks.add(projection);
                    } else if (targets.contains(seat.player())) {
                        marks.add(projection);
                    }
                }
                var role = content.role(seat.role());
                return new GrimoireEntry(seat.player(), role.id(), seat.effectiveTeam().name(), role.archetype().name(),
                    seat.alive(), marks);
            };
        }

        private int clockwiseDistance(int start, int end) {
            return Math.floorMod(end - start, seats.size());
        }
    }

    private record EntryChange(int index, GrimoireEntry value) {}

    private record SnapshotKey(int size, List<EntryChange> changes, int hash) {
        @Override public int hashCode() { return hash; }
    }

    private static final class Snapshots {
        private final List<Seat> seats;
        private final InformationValue truth;
        private final Function<InformationValue, ExactWork<Void>> visitor;
        private final Set<SnapshotKey> seen;

        private Snapshots(List<Seat> seats, InformationValue truth, Function<InformationValue, ExactWork<Void>> visitor) {
            this.seats = seats;
            this.truth = truth;
            this.visitor = visitor;
            this.seen = truth == null ? null : new HashSet<>();
        }

        ExactWork<Void> beginVisit(Function<Seat, GrimoireEntry> entry) {
            if (seen == null) {
                return ExactWork.sequence(seats, seat -> ExactWork.completed(entry.apply(seat)))
                    .map(InformationValue::grimoire).then(visitor);
            }
            var values = new SegmentedList.Builder<GrimoireEntry>();
            var changes = new SegmentedList.Builder<EntryChange>();
            int[] hash = {1};
            return DomainSearch.visit(IntStream.range(0, seats.size()).iterator(), index -> {
                var value = entry.apply(seats.get(index));
                values.add(value);
                if (index >= truth.grimoire().size() || !truth.grimoire().get(index).equals(value)) {
                    var change = new EntryChange(index, value);
                    changes.add(change);
                    hash[0] = 31 * hash[0] + change.hashCode();
                }
                return ExactWork.completed(null);
            }).then(ignored -> {
                var value = InformationValue.grimoire(values.seal());
                var differences = changes.seal();
                if (differences.isEmpty() && value.equals(truth)
                        || !seen.add(new SnapshotKey(seats.size(), differences, hash[0]))) {
                    return ExactWork.completed(null);
                }
                return visitor.apply(value);
            });
        }
    }

    // Immutable roster-alternative recipe; it never calls back into the live service.
    private record Alternatives(UUID observer, InformationValue truth, MarkInputs marks, List<String> possibleRoles,
            Set<UUID> fixedPlayers, int round) implements WorldRecipeInputs.Recipe {
        @Override
        public ExactWork<List<InformationValue>> beginEnumeration(PublicWorldQuery.Inputs world) {
            return DomainSearch.collect(visitor -> beginVisit(world, visitor));
        }

        @Override
        public ExactWork<Void> beginVisit(PublicWorldQuery.Inputs world,
                Function<InformationValue, ExactWork<Void>> visitor) {
            return beginAlternatives(world, visitor, truth);
        }

        @Override
        public ExactWork<Void> beginVisit(PublicWorldQuery.Inputs world, InformationCandidateStore store,
                Function<InformationValue, ExactWork<Void>> visitor) {
            if (store == null) return beginVisit(world, visitor);
            return PreparedCandidatePages.beginDistinct(store, visitor, append -> beginAlternatives(world, append, null));
        }

        private ExactWork<Void> beginAlternatives(PublicWorldQuery.Inputs world,
                Function<InformationValue, ExactWork<Void>> visitor, InformationValue localIndexBaseline) {
            var snapshots = new Snapshots(marks.seats(), localIndexBaseline, visitor);
            return ExactWork.completed(truth).then(visitor)
                .then(ignored -> marks.beginVisit(world.content(), snapshots::beginVisit))
                .then(ignored -> beginRosterAlternatives(world, snapshots));
        }

        private ExactWork<Void> beginRosterAlternatives(PublicWorldQuery.Inputs world, Snapshots snapshots) {
            var actual = new LinkedHashMap<UUID, String>();
            marks.seats().forEach(seat -> actual.put(seat.player(), seat.role()));
            var living = marks.seats().stream().filter(Seat::alive).map(Seat::player).filter(player -> !player.equals(observer)).toList();
            var replacements = LongStream.range(0, (long) living.size() * possibleRoles.size()).<Map<UUID, String>>mapToObj(index -> {
                var player = living.get((int) (index / possibleRoles.size()));
                var role = possibleRoles.get((int) (index % possibleRoles.size()));
                if (role.equals(actual.get(player))) return null;
                var assignment = new LinkedHashMap<>(actual);
                assignment.put(player, role);
                return assignment;
            }).iterator();
            Function<Map<UUID, String>, ExactWork<Boolean>> possible = assignment -> {
                if (assignment == null || !preservesProjectedActions(world.content(), assignment)) return ExactWork.completed(false);
                var query = new PublicWorldQuery(world);
                assignment.forEach((player, role) -> query.role(player, candidate -> candidate.id().equals(role)));
                return query.beginWork();
            };
            Function<Map<UUID, String>, ExactWork<Void>> visit = assignment -> snapshots.beginVisit(
                seat -> rosterEntry(world.content(), assignment, seat));
            var replace = DomainSearch.visit(replacements, possible, Function.identity(), visit);
            if (living.size() < 2) return replace;
            return replace.then(ignored -> DomainSearch.visit(new PlayerCombinations(living, 2), pair -> {
                var assignment = new LinkedHashMap<>(actual);
                assignment.put(pair.getFirst(), actual.get(pair.getLast()));
                assignment.put(pair.getLast(), actual.get(pair.getFirst()));
                return possible.apply(assignment).then(found ->
                    found ? visit.apply(assignment) : ExactWork.completed(null));
            }));
        }

        private GrimoireEntry rosterEntry(ContentCatalog content, Map<UUID, String> assignment, Seat seat) {
            var role = content.role(assignment.get(seat.player()));
            return new GrimoireEntry(seat.player(), role.id(), role.team().name(), role.archetype().name(), seat.alive(),
                marks.projected().getOrDefault(seat.player(), List.of()).stream().map(ProjectedMark::mark).toList());
        }

        /** Reuse marks only when their source actors and visible opportunities still exist in the displayed roster. */
        private boolean preservesProjectedActions(ContentCatalog content, Map<UUID, String> assignment) {
            var candidateRoles = assignment.values().stream().map(content::role).toList();
            var currentRoles = marks.seats().stream().map(seat -> content.role(seat.role())).toList();
            if (!projectedAbilityIds(candidateRoles).equals(projectedAbilityIds(currentRoles))) return false;
            for (var opportunity : marks.opportunities()) {
                if (!content.role(assignment.get(opportunity.actor())).abilityIds().contains(opportunity.abilityId())) return false;
            }
            for (var seat : marks.seats()) {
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

        private Set<String> mechanicalAbilityIds(ContentCatalog content, RoleDefinition role) {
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
        var marks = captureMarkInputs();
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
        return PublicWorldQuery.beginCapture(session, observer, Set.of()).map(world ->
            new WorldRecipeInputs(world, new Alternatives(observer, truth, marks, roles, Set.copyOf(fixed), round)));
    }

    private MarkInputs captureMarkInputs() {
        var seats = session.playersBySeat().stream().map(player -> new Seat(player.id(), player.role().definition().id(),
            player.alive(), player.effectiveTeam())).toList();
        var positions = new HashMap<UUID, Integer>();
        for (int index = 0; index < seats.size(); index++) positions.put(seats.get(index).player(), index);
        var projected = projectedTruth().stream().collect(java.util.stream.Collectors.groupingBy(ProjectedMark::target,
            java.util.stream.Collectors.collectingAndThen(java.util.stream.Collectors.toList(), List::copyOf)));
        return new MarkInputs(seats, Map.copyOf(positions), Map.copyOf(projected),
            List.copyOf(session.ledger().grimoireOpportunitiesTonight(session.round())));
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
