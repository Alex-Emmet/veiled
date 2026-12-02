package net.methanium.veiled.game.knowledge.information.publicmodel;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleFamilies;
import net.methanium.veiled.game.content.role.definition.RoleModifierLifePolicy;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.role.RoleChangeRecord;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationIdentity;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;

public final class PublicWorldQuery {
    public sealed interface RoleBoundary {
        record Current() implements RoleBoundary {}
        record BeforeFact(long exclusiveFactId) implements RoleBoundary {}
        record BeforeNightResolution(int selectedRound) implements RoleBoundary {}
    }

    public record RoleAtBoundary(String roleId, int startRound) {}

    // Transitions hold, per declared boundary and subject, only the starting roles that recorded changes transform.
    public record Inputs(ContentCatalog content, RosterConfiguration configuration, List<UUID> seats,
            UUID observer, String apparentRole, boolean villagerAppearance, List<VisibleTeammate> teammates,
            Set<String> absentClaims, Map<RoleBoundary, Map<UUID, Map<String, RoleAtBoundary>>> transitions,
            Map<UUID, Boolean> life, Map<Long, MatchPhase> phases, long firstDeath, int round,
            MatchPhase phase, List<RoleDefinition> registrationPool) {
        public Inputs {
            seats = List.copyOf(seats);
            teammates = List.copyOf(teammates);
            absentClaims = Set.copyOf(absentClaims);
            transitions = transitions.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                Map.Entry::getKey, boundary -> boundary.getValue().entrySet().stream().collect(
                    java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey, subject -> Map.copyOf(subject.getValue())))));
            life = Map.copyOf(life);
            phases = Map.copyOf(phases);
            registrationPool = List.copyOf(registrationPool);
        }

        public RoleDefinition roleAt(UUID player, RoleDefinition starting, RoleBoundary boundary) {
            var result = transitionAt(player, starting, boundary);
            return result == null ? starting : content.role(result.roleId());
        }

        private RoleAtBoundary transitionAt(UUID player, RoleDefinition starting, RoleBoundary boundary) {
            var table = transitions.get(boundary);
            if (table == null) throw new IllegalStateException("Role boundary was not captured: " + boundary);
            return table.getOrDefault(player, Map.of()).get(starting.id());
        }
    }

    public record VisibleTeammate(UUID player, RoleArchetype archetype, boolean possibleGoon, boolean recruited) {}

    public static ExactWork<Inputs> beginCapture(GameSession session, UUID observer, Set<Long> historicalRegistrationFacts) {
        return beginCapture(session, observer, historicalRegistrationFacts, Set.of());
    }

    // Freezes participant fields and the history cutoff now, then reads the fixed prefix under the caller's budget.
    public static ExactWork<Inputs> beginCapture(GameSession session, UUID observer, Set<Long> historicalRegistrationFacts,
            Set<Integer> selectedRounds) {
        var history = new HistoryPrefix(session.ledger());
        int round = session.round();
        MatchPhase phase = session.phase();
        var content = session.content();
        var configuration = session.rosterConfiguration();
        var viewer = session.player(observer);
        var apparent = viewer.role().apparentDefinition();
        var viewerTeam = viewer.effectiveTeam();
        var seats = new ArrayList<UUID>();
        var teammates = new ArrayList<VisibleTeammate>();
        var life = new LinkedHashMap<UUID, Boolean>();
        for (var player : session.playersBySeat()) {
            seats.add(player.id());
            life.put(player.id(), player.alive());
            if (viewerTeam != Team.BAD || player.effectiveTeam() != Team.BAD) continue;
            var role = player.role().definition();
            teammates.add(new VisibleTeammate(player.id(), role.archetype(),
                RoleFamilies.GOON.contains(role.id()), player.effectiveTeam() != role.team()));
        }
        var requestedFacts = historicalRegistrationFacts.stream().filter(id -> id != Long.MAX_VALUE).sorted().toList();
        var boundaries = new LinkedHashSet<RoleBoundary>();
        boundaries.add(new RoleBoundary.Current());
        boundaries.add(new RoleBoundary.BeforeNightResolution(round));
        selectedRounds.stream().sorted().forEach(selected -> boundaries.add(new RoleBoundary.BeforeNightResolution(selected)));
        requestedFacts.forEach(id -> boundaries.add(new RoleBoundary.BeforeFact(id)));
        var registrationPool = CandidateRoles.ids(session).stream().sorted().map(content::role).toList();
        var delivered = viewer.knowledge().history().retainBaseline();

        return new ExactWork.Capture<>("Cancelled world capture", "World capture is incomplete") {
            private record Normalization(RoleBoundary boundary, UUID player, String starting) {}
            private final Set<String> absentClaims = new LinkedHashSet<>();
            private final Map<UUID, List<RecordedFact<RoleChangeRecord>>> changes = new LinkedHashMap<>();
            private final Map<RoleBoundary, Map<UUID, Map<String, RoleAtBoundary>>> transitions = new LinkedHashMap<>();
            private final Map<Long, MatchPhase> phases = new LinkedHashMap<>();
            private final java.util.Iterator<Long> phaseFacts = requestedFacts.iterator();
            private java.util.Iterator<Normalization> normalization;
            private long knowledgeCursor;
            private boolean knowledgeComplete;
            private long firstDeath = Long.MAX_VALUE;

            @Override
            protected Inputs capture(ResolutionWorkBudget budget) {
                while (!knowledgeComplete) {
                    if (!budget.trySpend()) return null;
                    var row = delivered.nextRowAfter(knowledgeCursor);
                    if (row == null) {
                        delivered.close();
                        knowledgeComplete = true;
                        break;
                    }
                    knowledgeCursor = row.id();
                    if (!row.visibleAt(delivered.revision())) continue;
                    var entry = row.value();
                    if (entry.source().equals("instigator_safe_claims") || entry.source().equals("snitch_safe_claims"))
                        absentClaims.addAll(entry.value().roleIds());
                }
                while (phaseFacts.hasNext()) {
                    if (!budget.trySpend()) return null;
                    long id = phaseFacts.next();
                    if (id < 1 || id > history.throughFact()) throw new IllegalArgumentException("Fact is outside captured history");
                    phases.put(id, session.ledger().fact(id).orElseThrow().context().phase());
                }
                boolean scanned = history.visit(budget, fact -> {
                    if (fact.value() instanceof RoleChangeRecord change) {
                        changes.computeIfAbsent(change.player(), ignored -> new ArrayList<>())
                            .add(new RecordedFact<>(fact.id(), fact.context(), change));
                    }
                    if (fact.value() instanceof DeathRecord) firstDeath = Math.min(firstDeath, fact.id());
                });
                if (!scanned) return null;
                if (normalization == null) normalization = boundaries.stream().flatMap(boundary -> {
                    transitions.put(boundary, new LinkedHashMap<>());
                    return changes.entrySet().stream().flatMap(subject -> subject.getValue().stream()
                        .map(change -> change.value().previousRole()).distinct()
                        .map(starting -> new Normalization(boundary, subject.getKey(), starting)));
                }).toList().iterator();
                while (normalization.hasNext()) {
                    if (!budget.trySpend()) return null;
                    var next = normalization.next();
                    var reached = transform(changes.get(next.player()), next.starting(), next.boundary());
                    if (reached.startRound() != 0 || !reached.roleId().equals(next.starting()))
                        transitions.get(next.boundary()).computeIfAbsent(next.player(), ignored -> new LinkedHashMap<>())
                            .put(next.starting(), reached);
                }
                changes.clear();
                return new Inputs(content, configuration, seats, observer, apparent.id(),
                    apparent.team() == Team.GOOD && apparent.archetype() == RoleArchetype.VILLAGER,
                    teammates, absentClaims, transitions, life, phases, firstDeath, round, phase, registrationPool);
            }

            @Override
            protected void cancelPending() {
                forgetResult();
                delivered.close();
                absentClaims.clear();
                changes.clear();
                transitions.clear();
                phases.clear();
            }
        };
    }

    // Applies a recorded change only when its previous role equals the role reached so far.
    private static RoleAtBoundary transform(List<RecordedFact<RoleChangeRecord>> changes, String starting, RoleBoundary boundary) {
        String role = starting;
        int start = 0;
        for (var fact : changes) {
            boolean included = switch (boundary) {
                case RoleBoundary.Current ignored -> true;
                case RoleBoundary.BeforeFact before -> fact.id() < before.exclusiveFactId();
                case RoleBoundary.BeforeNightResolution night -> fact.context().round() < night.selectedRound()
                    || fact.context().round() == night.selectedRound() && fact.context().phase() != MatchPhase.NIGHT_RESOLUTION;
            };
            if (included && fact.value().previousRole().equals(role)) {
                role = fact.value().newRole();
                if (boundary instanceof RoleBoundary.BeforeNightResolution)
                    start = fact.context().round() + (fact.context().phase() == MatchPhase.NIGHT_RESOLUTION ? 1 : 0);
            }
        }
        return new RoleAtBoundary(role, start);
    }

    private final Inputs inputs;
    private final GameSession legacySession;
    private final Map<UUID, Predicate<RoleDefinition>> roles = new LinkedHashMap<>();
    private record RegistrationSubject(UUID player, boolean alive, long factId) {}
    private final Map<RegistrationSubject, Predicate<RegistrationIdentity>> registrations = new LinkedHashMap<>();
    private record RoleWitness(List<UUID> players, java.util.function.BiPredicate<UUID, RoleDefinition> predicate) {}
    private final List<RoleWitness> witnesses = new ArrayList<>();

    public PublicWorldQuery(GameSession session, UUID observer) {
        this(beginCapture(session, observer, Set.of(),
            java.util.stream.IntStream.rangeClosed(0, session.round()).boxed().collect(java.util.stream.Collectors.toSet())).finishBlocking(), session);
    }

    public PublicWorldQuery(Inputs inputs) {
        this(inputs, null);
    }

    private PublicWorldQuery(Inputs inputs, GameSession legacySession) {
        this.inputs = inputs;
        this.legacySession = legacySession;
        role(inputs.observer(), candidate -> candidate.id().equals(inputs.apparentRole()) || inputs.villagerAppearance()
            && candidate.id().equals("mummer"));
        for (var teammate : inputs.teammates()) {
            role(teammate.player(), candidate -> teammate.possibleGoon()
                ? RoleFamilies.GOON.contains(candidate.id()) || candidate.team() == Team.BAD
                    && candidate.archetype() == RoleArchetype.ACCOMPLICE
                : (teammate.recruited() || candidate.team() == Team.BAD) && candidate.archetype() == teammate.archetype());
        }
    }

    public PublicWorldQuery role(UUID player, Predicate<RoleDefinition> predicate) {
        return roleBeforeNight(player, Integer.MAX_VALUE, predicate);
    }

    private RoleDefinition roleAt(UUID player, RoleDefinition starting, int selectedRound) {
        return inputs.roleAt(player, starting, selectedRound == Integer.MAX_VALUE
            ? new RoleBoundary.Current() : new RoleBoundary.BeforeNightResolution(selectedRound));
    }

    public PublicWorldQuery roleBeforeNight(UUID player, Predicate<RoleDefinition> predicate) {
        return roleBeforeNight(player, inputs.round(), predicate);
    }

    public PublicWorldQuery roleBeforeNight(UUID player, int selectedRound, Predicate<RoleDefinition> predicate) {
        return roleBeforeNight(player, selectedRound, (role, start) -> predicate.test(role));
    }

    public PublicWorldQuery roleBeforeNight(UUID player, int selectedRound, BiPredicate<RoleDefinition, Integer> predicate) {
        roles.merge(player, starting -> matchesRoleBeforeNight(player, starting, selectedRound, predicate), Predicate::and);
        return this;
    }

    public PublicWorldQuery somePlayer(List<UUID> players, Predicate<RoleDefinition> predicate) {
        return somePlayerBeforeNight(players, Integer.MAX_VALUE, predicate);
    }

    public PublicWorldQuery somePlayerBeforeNight(List<UUID> players, Predicate<RoleDefinition> predicate) {
        return somePlayerBeforeNight(players, inputs.round(), predicate);
    }

    public PublicWorldQuery somePlayerBeforeNight(List<UUID> players, int selectedRound, Predicate<RoleDefinition> predicate) {
        return somePlayerBeforeNight(players, selectedRound, (role, start) -> predicate.test(role));
    }

    public PublicWorldQuery somePlayerBeforeNight(List<UUID> players, int selectedRound, BiPredicate<RoleDefinition, Integer> predicate) {
        if (players.size() == 1) return roleBeforeNight(players.getFirst(), selectedRound, predicate);
        witnesses.add(new RoleWitness(List.copyOf(players), (player, starting) ->
            matchesRoleBeforeNight(player, starting, selectedRound, predicate)));
        return this;
    }

    private boolean matchesRoleBeforeNight(UUID player, RoleDefinition starting, int selectedRound,
            BiPredicate<RoleDefinition, Integer> predicate) {
        var boundary = selectedRound == Integer.MAX_VALUE
            ? new RoleBoundary.Current() : new RoleBoundary.BeforeNightResolution(selectedRound);
        var transition = inputs.transitionAt(player, starting, boundary);
        if (transition == null) return predicate.test(starting, 0);
        return predicate.test(inputs.content().role(transition.roleId()), transition.startRound());
    }

    public PublicWorldQuery someRegistration(List<UUID> players, Predicate<RegistrationIdentity> predicate) {
        witnesses.add(new RoleWitness(List.copyOf(players), (player, role) ->
            identities(roleAt(player, role, Integer.MAX_VALUE), inputs.life().get(player), Long.MAX_VALUE).stream().anyMatch(predicate)));
        return this;
    }

    public PublicWorldQuery registration(UUID player, Predicate<RegistrationIdentity> predicate) {
        return registration(player, inputs.life().get(player), predicate);
    }

    public PublicWorldQuery registration(UUID player, boolean alive, Predicate<RegistrationIdentity> predicate) {
        return registrationAt(player, alive, Long.MAX_VALUE, predicate);
    }

    public PublicWorldQuery registrationAt(UUID player, boolean alive, long factId, Predicate<RegistrationIdentity> predicate) {
        registrations.merge(new RegistrationSubject(player, alive, factId), predicate, Predicate::and);
        return this;
    }

    public boolean possible() {
        var cursor = new Cursor(legacySession);
        while (!cursor.step()) {}
        return cursor.possible();
    }

    public Cursor begin() {
        return new Cursor(null);
    }

    public ExactWork<Boolean> beginWork() {
        var cursor = begin();
        return ExactWork.stepped(cursor::step, cursor::possible, "Public world search is incomplete");
    }

    private Predicate<RoleDefinition> seatPredicate(UUID player) {
        Predicate<RoleDefinition> predicate = role -> !inputs.absentClaims().contains(role.id());
        predicate = predicate.and(roles.getOrDefault(player, role -> true));
        for (var entry : registrations.entrySet()) {
            if (!entry.getKey().player().equals(player)) continue;
            predicate = predicate.and(role -> identities(roleAtFact(player, role, entry.getKey().factId()),
                entry.getKey().alive(), entry.getKey().factId()).stream().anyMatch(entry.getValue()));
        }
        return predicate;
    }

    public final class Cursor {
        private record WitnessStep(List<Set<String>> constraints, int witness, int player) {}
        private final Deque<WitnessStep> pending = new ArrayDeque<>();
        private final List<RoleWitness> required = List.copyOf(witnesses);
        private final RosterPlanner planner = new RosterPlanner(inputs.content());
        private final GameSession synchronousCacheOwner;
        private final Deque<List<Set<String>>> rosterCandidates = new ArrayDeque<>();
        private final List<Set<String>> seatConstraints = new ArrayList<>();
        private List<RoleDefinition> pool;
        private Predicate<RoleDefinition> seatPredicate;
        private Set<String> seatAllowed;
        private int roleIndex;
        private RosterPlanner.MatchingCursor roster;
        private boolean found;
        private boolean complete;

        private Cursor(GameSession synchronousCacheOwner) {
            this.synchronousCacheOwner = synchronousCacheOwner;
        }

        // Each step performs one bounded operation: one seat-role check, one witness expansion or one roster node.
        public boolean step() {
            if (complete) return true;
            if (seatConstraints.size() < inputs.seats().size()) {
                initializeSeat();
                return false;
            }
            if (roster != null) {
                if (!roster.step()) return false;
                found = roster.possible();
                roster = null;
            } else if (!rosterCandidates.isEmpty()) {
                var candidates = rosterCandidates.removeFirst();
                if (synchronousCacheOwner != null) {
                    found = synchronousCacheOwner.information().publicWorldPossible(inputs.configuration(), candidates);
                } else {
                    roster = planner.beginMatching(inputs.configuration(),
                        candidates.stream().<Predicate<RoleDefinition>>map(ids -> role -> ids.contains(role.id())).toList());
                }
            } else if (!pending.isEmpty()) {
                var next = pending.removeFirst();
                if (next.witness() == required.size()) addObserverIdentity(next);
                else addWitness(next);
            }
            complete = found || roster == null && rosterCandidates.isEmpty() && pending.isEmpty();
            return complete;
        }

        public boolean possible() {
            if (!complete) throw new IllegalStateException("Public world search is incomplete");
            return found;
        }

        private void initializeSeat() {
            if (pool == null)
                pool = inputs.configuration().possibleRoleIds().stream().sorted().map(inputs.content()::role).toList();
            if (seatPredicate == null) {
                seatPredicate = PublicWorldQuery.this.seatPredicate(inputs.seats().get(seatConstraints.size()));
                seatAllowed = new LinkedHashSet<>();
                roleIndex = 0;
            }
            if (roleIndex < pool.size()) {
                var role = pool.get(roleIndex++);
                if (seatPredicate.test(role)) seatAllowed.add(role.id());
                return;
            }
            seatConstraints.add(Set.copyOf(seatAllowed));
            seatPredicate = null;
            seatAllowed = null;
            if (seatConstraints.size() == inputs.seats().size())
                pending.add(new WitnessStep(List.copyOf(seatConstraints), 0, 0));
        }

        private void addObserverIdentity(WitnessStep next) {
            int observerSeat = inputs.seats().indexOf(inputs.observer());
            var identities = next.constraints().get(observerSeat).stream().sorted().toList();
            if (next.player() == identities.size()) return;

            pending.addFirst(new WitnessStep(next.constraints(), next.witness(), next.player() + 1));
            String identity = identities.get(next.player());
            var narrowed = new ArrayList<>(next.constraints());
            narrowed.set(observerSeat, Set.of(identity));
            String current = roleAt(inputs.observer(), inputs.content().role(identity), Integer.MAX_VALUE).id();
            if (!current.equals(inputs.apparentRole()) && current.equals("mummer")) {
                for (int subject = 0; subject < narrowed.size(); subject++) {
                    var allowed = new HashSet<>(narrowed.get(subject));
                    allowed.remove(inputs.apparentRole());
                    narrowed.set(subject, Set.copyOf(allowed));
                }
            }
            rosterCandidates.add(narrowed);
        }

        private void addWitness(WitnessStep next) {
            var witness = required.get(next.witness());
            if (next.player() == witness.players().size()) return;

            var player = witness.players().get(next.player());
            pending.addFirst(new WitnessStep(next.constraints(), next.witness(), next.player() + 1));
            int seat = inputs.seats().indexOf(player);
            if (seat < 0) throw new IllegalArgumentException("Unknown public witness " + player);
            var allowed = next.constraints().get(seat).stream().filter(id -> witness.predicate().test(player, inputs.content().role(id)))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
            if (allowed.isEmpty()) return;

            var narrowed = new ArrayList<>(next.constraints());
            narrowed.set(seat, allowed);
            pending.addFirst(new WitnessStep(narrowed, next.witness() + 1, 0));
        }
    }

    private List<RegistrationIdentity> identities(RoleDefinition role, boolean alive, long factId) {
        var pool = inputs.registrationPool();
        List<RegistrationIdentity> values = List.of(new RegistrationIdentity(role.id(), role.team(), role.archetype()));
        for (var binding : role.registrationModifiers()) {
            if (!alive && binding.lifePolicy() != RoleModifierLifePolicy.ALIVE_OR_DEAD) continue;
            values = values.stream().flatMap(identity -> binding.modifier().publicPossibilities(pool, identity).stream())
                .distinct().toList();
        }
        var expanded = new LinkedHashSet<>(values);
        if (role.id().equals("apprentice") || role.id().equals("heir")) {
            for (var team : Team.values())
                expanded.add(new RegistrationIdentity(role.id(), team, role.archetype()));
        }
        if (RoleFamilies.GOON.contains(role.id())) {
            for (var team : Team.values())
                expanded.add(new RegistrationIdentity("goon", team, RoleArchetype.NEUTRAL));
            expanded.removeIf(identity -> identity.roleId().equals("goon_burdener"));
        }
        if (role.id().equals("mummer")) {
            expanded.clear();
            pool.stream().filter(candidate -> candidate.team() == Team.GOOD && candidate.archetype() == RoleArchetype.VILLAGER)
                .forEach(candidate -> expanded.add(new RegistrationIdentity(candidate.id(), candidate.team(), candidate.archetype())));
        }
        var phase = factId == Long.MAX_VALUE ? inputs.phase() : java.util.Objects.requireNonNull(inputs.phases().get(factId),
            "Historical registration fact was not captured");
        if (phase == MatchPhase.NIGHT_RESOLUTION && inputs.configuration().possibleRoleIds().contains("forger"))
            pool.stream().filter(candidate -> candidate.team() == Team.GOOD)
                .forEach(candidate -> expanded.add(new RegistrationIdentity(candidate.id(), candidate.team(), candidate.archetype())));
        if (role.id().equals("mimic")) {
            if (inputs.firstDeath() < factId)
                pool.forEach(candidate -> expanded.add(new RegistrationIdentity(candidate.id(), candidate.team(), candidate.archetype())));
        }
        return List.copyOf(expanded);
    }

    private RoleDefinition roleAtFact(UUID player, RoleDefinition starting, long factId) {
        return inputs.roleAt(player, starting, factId == Long.MAX_VALUE
            ? new RoleBoundary.Current() : new RoleBoundary.BeforeFact(factId));
    }
}
