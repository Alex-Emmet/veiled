package net.methanium.veiled.presentation.journal.storage;

import java.util.List;
import java.util.function.ToLongFunction;
import net.methanium.veiled.game.history.output.CommittedHistoryBatch;
import net.methanium.veiled.game.knowledge.information.lunatic.LunaticPresentedIdentity;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;

final class JournalInputSize {
    private JournalInputSize() {}

    // Charge nested immutable values conservatively even when they share the same objects.
    static long bytes(JournalWork work) {
        return 128 + switch (work) {
            case JournalIntroduction intro -> items(intro.possibleRoles(), JournalInputSize::role)
                + items(intro.players(), player -> 64 + text(player.name()) + role(player.actual()) + role(player.apparent()))
                + items(intro.presentations(), fact -> 128 + presentation(fact.value()));
            case JournalWork.Events events -> items(events.batch().entries(), JournalInputSize::entry);
        };
    }

    private static long entry(CommittedHistoryBatch.Entry entry) {
        return 192 + switch (entry) {
            case CommittedHistoryBatch.PhaseStarted ignored -> 0;
            case CommittedHistoryBatch.AbilityChoice value -> text(value.abilityId()) + target(value.target());
            case CommittedHistoryBatch.AbilityResolved value -> text(value.abilityId()) + target(value.target());
            case CommittedHistoryBatch.InputWindowTransition ignored -> 128;
            case CommittedHistoryBatch.InformationDelivered value -> values(value.subject().players())
                + text(value.sourceAbilityId()) + information(value.mechanicalValue()) + information(value.deliveredValue());
            case CommittedHistoryBatch.Nomination ignored -> 0;
            case CommittedHistoryBatch.VoteResolved value -> 128 + values(value.vote().shownYes())
                + values(value.vote().effectiveYes()) + items(value.vote().qualificationBlocks(), block ->
                    128 + text(block.sourceRoleId()) + text(block.ruleId()) + text(block.sourceAbilityId()) + text(block.statusId()));
            case CommittedHistoryBatch.PlacementActivated value -> 64 + text(value.effect().sourceAbilityId());
            case CommittedHistoryBatch.ExecutionOrder value -> 2 * values(value.entries());
            case CommittedHistoryBatch.MorningDeaths value -> items(value.deaths(), JournalInputSize::death);
            case CommittedHistoryBatch.NightFacts value -> items(value.statuses(), status ->
                128 + text(status.abilityId()) + text(status.statusId()))
                + items(value.protections(), protection -> 128 + text(protection.abilityId()))
                + items(value.lethals(), lethal -> 128 + text(lethal.abilityId()));
            case CommittedHistoryBatch.Death value -> death(value.death());
            case CommittedHistoryBatch.LethalDeathLink ignored -> 0;
            case CommittedHistoryBatch.LunaticPresentationAssigned value -> 128 + presentation(value.fact().value());
            case CommittedHistoryBatch.GameEnded value -> text(value.outcome().ruleId()) + text(value.outcome().reasonTranslationKey());
            case CommittedHistoryBatch.UnresolvedEnd ignored -> 0;
        };
    }

    private static long role(JournalIntroduction.Role role) {
        return 64 + text(role.id()) + text(role.nameKey()) + text(role.abilityKey());
    }

    private static long presentation(LunaticPresentedIdentity.Assigned assigned) {
        var identity = assigned.subjectAtAssignment();
        return 192 + (identity == null ? 0
            : text(identity.actualRoleId()) + text(identity.functionalRoleId()) + text(identity.apparentRoleId()));
    }

    private static long death(DeathRecord death) {
        return 192 + (death.victimRole() == null ? 0 : text(death.victimRole().roleId()))
            + items(death.sources(), source -> 64 + text(source.abilityId()));
    }

    private static long target(AbilityTarget target) {
        return 64 + switch (target) {
            case AbilityTarget.NoTarget ignored -> 0;
            case AbilityTarget.PlayerTarget ignored -> 0;
            case AbilityTarget.PlayerDirectionTarget ignored -> 0;
            case AbilityTarget.PlayerListTarget value -> values(value.players());
            case AbilityTarget.PlayerRoleGuessTarget value -> text(value.roleId());
            case AbilityTarget.GuessListTarget value -> items(value.guesses(), guess -> 64 + text(guess.roleId()));
            case AbilityTarget.TextTarget value -> text(value.text());
            case AbilityTarget.RoleTarget value -> text(value.roleId());
        };
    }

    private static long information(InformationValue value) {
        long bytes = 0;
        while (value != null) {
            bytes += 128 + text(value.textValue()) + values(value.players()) + text(value.roleId())
                + items(value.roleIds(), JournalInputSize::text)
                + items(value.playerRoles(), pair -> 64 + text(pair.roleId()))
                + items(value.grimoire(), row -> 96 + text(row.roleId()) + text(row.team()) + text(row.archetype())
                    + items(row.marks(), mark -> 32 + text(mark.detailId())));
            var candidate = value.candidateRole();
            if (candidate != null) bytes += 64 + values(candidate.players()) + text(candidate.roleId());
            var received = value.receivedInformation();
            if (received == null) break;
            bytes += 96 + values(received.originalSubject().players()) + text(received.sourceId());
            value = received.deliveredValue();
        }
        return bytes;
    }

    private static long text(String value) { return value == null ? 0 : 48L + 2L * value.length(); }

    private static long values(List<?> values) { return 32L + 40L * values.size(); }

    private static <T> long items(List<T> values, ToLongFunction<T> bytes) {
        long total = 32L + 8L * values.size();
        for (T value : values) total += bytes.applyAsLong(value);
        return total;
    }
}
