package net.methanium.veiled.game.information;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.ability.AbilityAvailabilityContext;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.TargetSpecContext;
import net.methanium.veiled.game.history.GrimoireOpportunityRecord;
import net.methanium.veiled.game.history.NightStatusApplicationRecord;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RosterPlan;
import net.methanium.veiled.game.role.RosterPlanner;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.status.StatusFlag;
import net.methanium.veiled.game.status.StatusInstance;

public final class GrimoireService {
    private record ProjectedMark(UUID target, UUID sourceAbilityInstanceId, GrimoireMark mark) {}

    private final GameSession session;

    public GrimoireService(GameSession session) { this.session = session; }

    public void captureNightOpportunities() {
        for (GamePlayer actor : session.playersBySeat()) {
            if (!actor.alive()) continue;
            for (AbilityInstance ability : actor.abilities()) {
                var definition = ability.definition();
                List<GrimoireMark> projections = GrimoireProjections.forAbility(definition.id());
                if (projections.isEmpty() || definition.actionWindow() != net.methanium.veiled.game.ability.ActionWindow.NIGHT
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
        GamePlayer observerPlayer = session.player(observer);
        String observerRole = observerPlayer.role().definition().id();
        RosterPlanner planner = new RosterPlanner(session.content());
        RosterConfiguration configuration = session.rosterConfiguration();
        for (RoleDefinition actual : session.roster().selectedRoles()) {
            if (actual.id().equals(observerRole)) continue;
            planner.findIncludingExcluding(configuration, session.players().size(), observerRole, actual.id())
                .ifPresent(plan -> addAssignmentsForPlan(candidates, observer, observerRole, plan));
        }
    }

    private void addAssignmentsForPlan(Set<InformationValue> candidates, UUID observer, String observerRole,
            RosterPlan plan) {
        RoleDefinition ownRole = session.content().role(observerRole);
        List<GamePlayer> players = session.playersBySeat().stream()
            .filter(player -> !player.id().equals(observer)).toList();
        List<RoleDefinition> roles = plan.selectedRoles().stream()
            .filter(role -> !role.id().equals(observerRole))
            .sorted(Comparator.comparing(RoleDefinition::id)).toList();
        if (players.size() != roles.size()) throw new IllegalStateException("Alternative roster assignment does not match player count");
        for (int shift = 0; shift < roles.size(); shift++) {
            Map<UUID, RoleDefinition> assignment = new LinkedHashMap<>();
            assignment.put(observer, ownRole);
            for (int index = 0; index < players.size(); index++) {
                assignment.put(players.get(index).id(), roles.get((index + shift) % roles.size()));
            }
            candidates.add(buildSnapshot(projectedTruth(), assignment));
        }
    }

    private List<ProjectedMark> projectedTruth() {
        List<ProjectedMark> marks = new ArrayList<>(statusMarks());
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
            for (UUID player : targetPlayers(target)) {
                for (GrimoireMark projection : opportunity.projections()) {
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
            return new GrimoireEntry(player.id(), role.id(), role.team().name(),
                role.archetype().name(), player.alive(), marks);
        }).toList();
        return InformationValue.grimoire(entries);
    }

    private static List<UUID> targetPlayers(AbilityTarget target) {
        return switch (target) {
            case AbilityTarget.PlayerTarget player -> List.of(player.playerId());
            case AbilityTarget.PlayerListTarget list -> list.players();
            default -> List.of();
        };
    }
}
