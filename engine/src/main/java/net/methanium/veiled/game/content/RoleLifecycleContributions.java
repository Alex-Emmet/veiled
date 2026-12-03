package net.methanium.veiled.game.content;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import net.methanium.veiled.game.history.action.TerminalCancellationRecord;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.PublicNoticeEffect;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.session.state.GameSession;

public record RoleLifecycleContributions(List<NightOpening> nightOpening, List<MorningDeclaration> morningDeclarations,
        List<PostInformation> postInformation) {
    public static final RoleLifecycleContributions NONE = new RoleLifecycleContributions(List.of(), List.of(), List.of());

    public RoleLifecycleContributions {
        nightOpening = List.copyOf(nightOpening);
        morningDeclarations = List.copyOf(morningDeclarations);
        postInformation = List.copyOf(postInformation);
    }

    public static <T> ExactWork<T> invoke(GameSession session, String boundary, String mechanicId,
            Function<GameSession, ExactWork<T>> begin) {
        var occurrence = session.schedule().occurrence();
        var invocationId = UUID.randomUUID();
        return new ExactWork<>() {
            private ExactWork<T> work;
            private boolean cancellationRecorded;

            @Override
            public boolean advance(ResolutionWorkBudget budget) {
                if (!occurrence.equals(session.schedule().occurrence()))
                    throw new IllegalStateException("Stale " + boundary + " contribution: " + mechanicId);
                if (work == null) {
                    if (!budget.trySpend()) return false;
                    work = begin.apply(session);
                }
                return work.advance(budget);
            }

            @Override
            public T completedValue() { return work.completedValue(); }

            @Override
            public void cancel() {
                if (!cancellationRecorded) {
                    session.ledger().causalFact(session.factContext(), new TerminalCancellationRecord(
                        boundary, invocationId, null, null, mechanicId, occurrence.round(), occurrence.round()));
                    cancellationRecorded = true;
                }
                if (work != null) work.cancel();
            }
        };
    }

    public record NightOpening(String mechanicId, IntPredicate eligibleRound, Predicate<AbilityInstance> abilityFilter) {}

    public record MorningDeclaration(String mechanicId, Function<GameSession, ExactWork<List<PublicNoticeEffect>>> begin) {}
    public record PostInformation(String mechanicId, Function<GameSession, ExactWork<List<AbilityResolution>>> begin) {}
}
