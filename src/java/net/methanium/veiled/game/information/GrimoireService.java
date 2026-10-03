package net.methanium.veiled.game.information;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RosterPreflight;
import net.methanium.veiled.game.role.RoleArchetype;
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
        Map<UUID, RoleDefinition> assignment = new LinkedHashMap<>();
        session.playersBySeat().forEach(player -> assignment.put(player.id(), player.role().definition()));
        // Change one identity at a time. More complicated worlds need their own complete action history.
        for (var player : session.playersBySeat()) {
            if (player.id().equals(observer) || !player.alive()) continue;
            var actual = player.role().definition();
            for (String roleId : session.possibleRoleIds().stream().sorted().toList()) {
                if (roleId.equals(actual.id())) continue;
                assignment.put(player.id(), session.content().role(roleId));
                if (plausibleToObserver(observer, assignment) && legalRoster(assignment) && preservesProjectedActions(assignment)) {
                    candidates.add(buildSnapshot(projectedTruth(), assignment));
                }
            }
            assignment.put(player.id(), actual);
        }
    }

    private boolean legalRoster(Map<UUID, RoleDefinition> assignment) {
        var roles = List.copyOf(assignment.values());
        var counts = new RosterCounts(
            (int) roles.stream().filter(role -> role.archetype() == RoleArchetype.VILLAGER).count(),
            (int) roles.stream().filter(role -> role.archetype() == RoleArchetype.BURDENER).count(),
            (int) roles.stream().filter(role -> role.archetype() == RoleArchetype.ACCOMPLICE).count(),
            (int) roles.stream().filter(role -> role.archetype() == RoleArchetype.INSTIGATOR).count());
        return RosterPreflight.validate(session.rosterConfiguration(), new RoleRoster(assignment, roles, counts),
            session.content()).isEmpty();
    }

    private boolean plausibleToObserver(UUID observer, Map<UUID, RoleDefinition> assignment) {
        GamePlayer viewer = session.player(observer);
        if (!assignment.get(observer).id().equals(viewer.role().apparentDefinition().id())) return false;
        Set<String> knownAbsent = viewer.knowledge().entries().stream()
            .filter(entry -> entry.source().equals("instigator_safe_claims") || entry.source().equals("snitch_safe_claims"))
            .flatMap(entry -> entry.value().roleIds().stream()).collect(java.util.stream.Collectors.toSet());
        if (assignment.values().stream().anyMatch(role -> knownAbsent.contains(role.id()))) return false;
        if (viewer.role().definition().team() == Team.BAD) {
            for (GamePlayer known : session.playersBySeat()) {
                if (known.role().definition().team() != Team.BAD) continue;
                RoleDefinition candidate = assignment.get(known.id());
                if (candidate.team() != Team.BAD || candidate.archetype() != known.role().definition().archetype()) return false;
            }
        }
        return true;
    }

    private Set<String> projectedAbilityIds(java.util.Collection<RoleDefinition> roles) {
        return roles.stream().flatMap(role -> role.abilityIds().stream())
            .filter(id -> !GrimoireProjections.forAbility(id).isEmpty()).collect(java.util.stream.Collectors.toSet());
    }

    private Set<String> mechanicalAbilityIds(RoleDefinition role) {
        return role.abilityIds().stream().filter(id -> session.content().ability(id).dysfunctionPolicy()
            == net.methanium.veiled.game.ability.DysfunctionPolicy.NO_EFFECT).collect(java.util.stream.Collectors.toSet());
    }

    /** Reuse marks only when their source actors and visible opportunities still exist in the displayed roster. */
    private boolean preservesProjectedActions(Map<UUID, RoleDefinition> assignment) {
        if (!projectedAbilityIds(assignment.values()).equals(projectedAbilityIds(session.roster().selectedRoles()))) return false;
        for (var opportunity : session.ledger().grimoireOpportunitiesTonight(session.round())) {
            if (!assignment.get(opportunity.actor()).abilityIds().contains(opportunity.abilityId())) return false;
        }
        for (var player : session.playersBySeat()) {
            var candidate = assignment.get(player.id());
            // Some conditional poison sources have no target projection. Do not introduce or remove their actions either.
            if (!mechanicalAbilityIds(candidate).equals(mechanicalAbilityIds(player.role().definition()))) return false;
            // Keeping visible source actors fixed also preserves role-dependent target rules and availability.
            if (!projectedAbilityIds(List.of(player.role().definition())).isEmpty()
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
