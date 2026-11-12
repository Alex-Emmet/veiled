package net.methanium.veiled.game.core;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.death.*;
import net.methanium.veiled.game.role.*;

public final class CorePotentialManRules {
    private CorePotentialManRules() {}
    public record RedirectedAttack(UUID originalVictim, UUID instigator, int round, SuccessionCause cause,
            net.methanium.veiled.game.history.HistoricalIdentity originalIdentity, DeathRequest request) {}

    public static DeathInterceptor redirect() {
        return (context, request) -> {
            if (!request.replaceable() || !request.victim().equals(context.owner().id()) || request.sources().isEmpty())
                return new DeathInterception.Unchanged(request);
            int roll = context.session().random().betweenInclusive(0, 11);
            if (roll < 4) return new DeathInterception.Unchanged(request);
            RoleArchetype archetype = roll < 7 ? RoleArchetype.BURDENER : roll < 10 ? RoleArchetype.ACCOMPLICE : RoleArchetype.INSTIGATOR;
            var candidates = context.session().playersBySeat().stream().filter(player -> player.alive()
                && !player.id().equals(context.owner().id()) && player.role().definition().archetype() == archetype)
                .filter(player -> archetype != RoleArchetype.INSTIGATOR || successionPossible(context.session(), player.id())).toList();
            if (candidates.isEmpty()) return new DeathInterception.Unchanged(request);
            var target = context.session().random().choose(candidates);
            var redirected = new DeathRequest(target.id(), request.cause(), request.sources(), request.replaceable(), request.attempts(),
                archetype == RoleArchetype.INSTIGATOR ? SuccessionCause.POTENTIAL_MAN_REDIRECTION : null, request.executionIds());
            if (archetype == RoleArchetype.INSTIGATOR) context.session().ledger().causalFact(context.session().factContext(),
                new RedirectedAttack(context.owner().id(), target.id(), context.session().round(), SuccessionCause.POTENTIAL_MAN_REDIRECTION,
                    net.methanium.veiled.game.history.HistoricalIdentity.from(context.owner()), redirected));
            return new DeathInterception.Redirected(redirected);
        };
    }

    public static boolean successionPossible(GameSession session, UUID target) {
        boolean scarlet = session.players().stream().anyMatch(player -> player.alive()
            && player.role().definition().id().equals("scarlet_woman")
            && !session.statuses().hasFlag(player, net.methanium.veiled.game.status.StatusFlag.DUD_ABILITIES))
            && session.players().stream().filter(player -> player.alive()).count() >= 5;
        boolean imp = session.player(target).role().definition().id().equals("imp") && session.players().stream()
            .anyMatch(player -> player.alive() && player.effectiveTeam() == Team.BAD
                && player.role().definition().archetype() == RoleArchetype.ACCOMPLICE);
        return scarlet || imp;
    }

    public static void finalized(GameSession session, List<DeathRecord> deaths, java.util.Map<UUID, DeathRequest> requests) {
        for (var death : deaths) {
            if (death.victimRole() == null || !death.victimRole().roleId().equals("imp")) continue;
            boolean redirected = requests.get(death.victim()).successionCause() == SuccessionCause.POTENTIAL_MAN_REDIRECTION;
            if (!redirected || session.players().stream().anyMatch(player -> player.alive() && player.role().definition().id().equals("scarlet_woman")
                    && !session.statuses().hasFlag(player, net.methanium.veiled.game.status.StatusFlag.DUD_ABILITIES)
                    && death.livingBeforeBatch() >= 5)) continue;
            var successors = session.playersBySeat().stream().filter(player -> player.alive() && player.effectiveTeam() == Team.BAD
                && player.role().definition().archetype() == RoleArchetype.ACCOMPLICE).toList();
            if (!successors.isEmpty()) session.resolution().enqueueBatch(List.of(session.roles().transform(
                session.random().choose(successors).id(), session.content().role("imp"))));
        }
    }
}
