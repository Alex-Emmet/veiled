package net.methanium.veiled.game.information;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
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
        LinkedHashSet<InformationValue> candidates = new LinkedHashSet<>();
        candidates.add(truth);
        for (GrimoireOpportunityRecord opportunity :
                session.ledger().grimoireOpportunitiesTonight(session.round())) {
            if (opportunity.maySkip()) candidates.add(withOverride(opportunity, null));
            for (AbilityTarget target : opportunity.legalTargets()) {
                candidates.add(withOverride(opportunity, target));
            }
        }
        return List.copyOf(candidates);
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
        List<GrimoireEntry> entries = session.playersBySeat().stream().map(player -> {
            var role = player.role().definition();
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
