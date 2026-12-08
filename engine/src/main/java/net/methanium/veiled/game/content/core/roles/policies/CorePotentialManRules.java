package net.methanium.veiled.game.content.core.roles.policies;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.game.content.core.InstigatorSuccessionRules;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.action.ResultContextRecord;
import net.methanium.veiled.game.history.role.HistoricalIdentity;
import net.methanium.veiled.game.history.role.SuccessionRecord;
import net.methanium.veiled.game.mechanics.action.effect.role.RoleTransformEffect;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.death.model.SuccessionCause;
import net.methanium.veiled.game.mechanics.death.rules.DeathInterception;
import net.methanium.veiled.game.mechanics.death.rules.DeathInterceptor;
import net.methanium.veiled.game.mechanics.death.rules.DeathSettlementContribution;
import net.methanium.veiled.game.session.state.GameSession;

public final class CorePotentialManRules {
    private CorePotentialManRules() {}

    public static final DeathSettlementContribution SETTLEMENT = new DeathSettlementContribution() {
        @Override
        public Optional<ResultContextRecord> evidence(GameSession session, CommittedDeath death) {
            if (death.request().successionCause() != SuccessionCause.POTENTIAL_MAN_REDIRECTION) return Optional.empty();
            return redirectFact(session, death.request()).map(source -> new ResultContextRecord(
                ResultContextRecord.Kind.REDIRECTED_SUCCESSION, source.value().originalIdentity(),
                List.of(HistoricalIdentity.from(session.player(death.record().victim()))),
                List.of(source.id(), death.factId()), ""));
        }

        @Override
        public void afterBatch(GameSession session, List<DeathRecord> deaths, Map<UUID, DeathRequest> requests) {
            finalized(session, deaths, requests);
        }
    };

    public record RedirectedAttack(UUID originalVictim, UUID instigator, int round, SuccessionCause cause,
            HistoricalIdentity originalIdentity, DeathRequest request) implements HistoryFact {}

    public static DeathInterceptor redirect() {
        return (context, request) -> {
            if (!request.replaceable() || !request.victim().equals(context.owner().id()) || request.sources().isEmpty())
                return new DeathInterception.Unchanged(request);
            int roll = context.session().random().betweenInclusive(0, 11);
            if (roll < 4) return new DeathInterception.Unchanged(request);
            RoleArchetype archetype = roll < 7 ? RoleArchetype.BURDENER : roll < 10 ? RoleArchetype.ACCOMPLICE : RoleArchetype.INSTIGATOR;
            var candidates = context.session().playersBySeat().stream().filter(player -> player.alive()
                && !player.id().equals(context.owner().id()) && player.role().definition().archetype() == archetype)
                .filter(player -> archetype != RoleArchetype.INSTIGATOR || InstigatorSuccessionRules.potentialManCanRedirectTo(context.session(), player.id())).toList();
            if (candidates.isEmpty()) return new DeathInterception.Unchanged(request);
            var target = context.session().random().choose(candidates);
            var redirected = request.retarget(target.id(),
                archetype == RoleArchetype.INSTIGATOR ? SuccessionCause.POTENTIAL_MAN_REDIRECTION : null);
            if (archetype == RoleArchetype.INSTIGATOR) context.session().ledger().causalFact(context.session().factContext(),
                new RedirectedAttack(context.owner().id(), target.id(), context.session().round(), SuccessionCause.POTENTIAL_MAN_REDIRECTION,
                    HistoricalIdentity.from(context.owner()), redirected));
            return new DeathInterception.Redirected(redirected);
        };
    }

    private static Optional<RecordedFact<RedirectedAttack>> redirectFact(GameSession session, DeathRequest request) {
        var matches = session.ledger().facts(RedirectedAttack.class).stream().filter(fact -> {
            var attack = fact.value();
            return attack.instigator().equals(request.victim()) && (attack.request().equals(request)
                || !request.executionIds().isEmpty() && attack.request().executionIds().stream()
                    .anyMatch(request.executionIds()::contains));
        }).toList();
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }

    private static void finalized(GameSession session, List<DeathRecord> deaths,
            Map<UUID, DeathRequest> requests) {
        for (var death : deaths) {
            var candidates = InstigatorSuccessionRules.potentialManImpFallbackCandidates(
                session, death, requests.get(death.victim()));
            if (candidates.isEmpty()) continue;

            var successor = session.random().choose(candidates);
            var predecessor = HistoricalIdentity.from(session.player(death.victim()));
            var request = requests.get(death.victim());
            var redirect = redirectFact(session, request).orElse(null);
            var original = redirect == null ? null : redirect.value().originalIdentity();
            var event = session.roles().transformWithHistory(
                new RoleTransformEffect(original == null ? null : original.player(), successor.id(), "imp", predecessor, death, null),
                new SuccessionRecord.PotentialManRedirection(original, redirect == null ? 0 : redirect.id()), null);
            session.resolution().enqueueBatch(List.of(event));
        }
    }
}
