package net.methanium.veiled.game.history.output;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.knowledge.information.lunatic.LunaticPresentedIdentity;
import net.methanium.veiled.game.history.action.ChoiceInputWindowChanged;
import net.methanium.veiled.game.history.life.NightLethalAttemptRecord;
import net.methanium.veiled.game.history.life.LethalAttemptDeathLink;
import net.methanium.veiled.game.history.life.NightProtectionRecord;
import net.methanium.veiled.game.history.life.NightStatusApplicationRecord;
import net.methanium.veiled.game.history.meeting.VoteOutcomeRecord;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.meeting.board.BoardEntry;
import net.methanium.veiled.game.mechanics.meeting.board.BoardPlacementEffect;
import net.methanium.veiled.game.mechanics.meeting.board.BoardUpdate;
import net.methanium.veiled.game.session.state.GameOutcome;

public record CommittedHistoryBatch(List<Entry> entries) {
    public CommittedHistoryBatch { entries = List.copyOf(entries); }
    public static CommittedHistoryBatch single(Entry entry) { return new CommittedHistoryBatch(List.of(entry)); }

    public sealed interface Entry permits PhaseStarted, AbilityChoice, AbilityResolved, InformationDelivered,
            Nomination, VoteResolved, PlacementActivated, ExecutionOrder, MorningDeaths, NightFacts,
            Death, LethalDeathLink, LunaticPresentationAssigned, GameEnded, UnresolvedEnd, InputWindowTransition {}
    public enum Phase { INITIAL_INFORMATION, NIGHT, MORNING, DAY, MEETING }
    public record PhaseStarted(Phase phase) implements Entry {}
    public record AbilityChoice(UUID actor, String abilityId, AbilityTarget target) implements Entry {}
    public record AbilityResolved(UUID actor, String abilityId, AbilityTarget target, boolean successful) implements Entry {}
    public record InputWindowTransition(RecordedFact<ChoiceInputWindowChanged> fact) implements Entry {}
    public record InformationDelivered(UUID deliveryId, UUID observer, InformationSubject subject, String sourceAbilityId,
            InformationValue mechanicalValue, InformationValue deliveredValue, boolean unreliable) implements Entry {
        public InformationDelivered(UUID deliveryId, Observation observation) {
            this(deliveryId, observation.observer(), observation.subject(), observation.sourceAbilityId(),
                observation.mechanicalValue(), observation.deliveredValue(), observation.unreliable());
        }
    }
    public record Nomination(UUID nominator, UUID nominee) implements Entry {}
    public record VoteResolved(VoteOutcomeRecord vote, BoardUpdate update) implements Entry {}
    public record PlacementActivated(UUID nominee, BoardPlacementEffect effect) implements Entry {}
    public record ExecutionOrder(List<BoardEntry> entries) implements Entry {
        public ExecutionOrder { entries = List.copyOf(entries); }
    }
    public record MorningDeaths(int round, List<DeathRecord> deaths) implements Entry {
        public MorningDeaths { deaths = List.copyOf(deaths); }
    }
    public record NightFacts(List<NightStatusApplicationRecord> statuses, List<NightProtectionRecord> protections,
            List<NightLethalAttemptRecord> lethals) implements Entry {
        public NightFacts { statuses = List.copyOf(statuses); protections = List.copyOf(protections); lethals = List.copyOf(lethals); }
    }
    public record Death(DeathRecord death) implements Entry {}
    public record LethalDeathLink(LethalAttemptDeathLink link) implements Entry {}
    public record LunaticPresentationAssigned(RecordedFact<LunaticPresentedIdentity.Assigned> fact) implements Entry {}
    public record GameEnded(GameOutcome outcome) implements Entry {}
    public record UnresolvedEnd() implements Entry {}
}
