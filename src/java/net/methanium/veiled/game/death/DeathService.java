package net.methanium.veiled.game.death;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.history.RoleSnapshot;
import net.methanium.veiled.game.role.RoleModifierBinding;

public final class DeathService {
    private final GameSession session;
    private long nextBatchId;

    public DeathService(GameSession session) { this.session = session; }

    public List<DeathRecord> resolve(Collection<DeathRequest> requests) {
        return finalizeRequests(requests, true);
    }

    public DeathRequest interceptOnce(DeathRequest request) {
        return applyInterceptors(request);
    }

    @Deprecated
    public DeathRequest intercept(DeathRequest request) {
        return interceptOnce(request);
    }

    public List<DeathRecord> finalizeResolved(Collection<DeathRequest> requests) {
        return finalizeRequests(requests, false);
    }

    private List<DeathRecord> finalizeRequests(Collection<DeathRequest> requests, boolean intercept) {
        long batchId = nextBatchId++;
        int livingBefore = (int) session.players().stream().filter(GamePlayer::alive).count();
        Map<UUID, DeathRequest> merged = new LinkedHashMap<>();
        for (DeathRequest initial : requests) {
            DeathRequest request = intercept ? applyInterceptors(initial) : initial;
            if (request == null) continue;
            GamePlayer victim = session.player(request.victim());
            if (!victim.alive()) continue;
            DeathRequest previous = merged.get(victim.id());
            if (previous == null) {
                merged.put(victim.id(), request);
            } else {
                List<DeathSource> sources = new ArrayList<>(previous.sources());
                sources.addAll(request.sources());
                List<net.methanium.veiled.game.action.LethalAttempt> attempts =
                    new ArrayList<>(previous.attempts());
                attempts.addAll(request.attempts());
                merged.put(victim.id(), new DeathRequest(victim.id(), previous.cause(), sources,
                    previous.replaceable() && request.replaceable(), attempts));
            }
        }

        List<GamePlayer> victims = merged.keySet().stream()
            .map(session::player).filter(GamePlayer::alive).toList();
        Map<UUID, RoleSnapshot> snapshots = new LinkedHashMap<>();
        for (GamePlayer victim : victims) {
            var definition = victim.role().definition();
            snapshots.put(victim.id(), new RoleSnapshot(definition.id(), definition.team(), definition.archetype()));
        }
        for (GamePlayer victim : victims) victim.markDead();

        int livingAfter = livingBefore - victims.size();
        List<DeathRecord> records = new ArrayList<>();
        for (GamePlayer victim : victims) {
            DeathRequest request = merged.get(victim.id());
            DeathRecord record = new DeathRecord(victim.id(), request.cause(), session.round(),
                session.phase(), request.sources(), snapshots.get(victim.id()), batchId, livingBefore, livingAfter);
            session.ledger().death(session.factContext(), record);
            if (session.journal() != null) session.journal().death(record);
            session.audit("death", record.toString());
            records.add(record);
        }
        List<DeathRecord> finalized = List.copyOf(records);
        session.onDeathsFinalized(finalized);
        return finalized;
    }

    public DeathRecord resolve(UUID victim, DeathCause cause) {
        return resolve(List.of(new DeathRequest(victim, cause, List.of(), false))).stream()
            .findFirst().orElse(null);
    }

    private DeathRequest applyInterceptors(DeathRequest initial) {
        if (!initial.replaceable()) return initial;
        DeathRequest current = initial;
        for (GamePlayer player : session.players()) {
            if (player.role() == null) continue;
            for (RoleModifierBinding<DeathInterceptor> binding : player.role().definition().deathInterceptors()) {
                if (!binding.active(session, player)) continue;
                DeathInterception result = binding.modifier().intercept(
                    new DeathInterceptionContext(session, player, player.role()), current);
                current = switch (result) {
                    case DeathInterception.Unchanged unchanged -> unchanged.request();
                    case DeathInterception.Redirected redirected -> redirected.request();
                    case DeathInterception.Cancelled ignored -> null;
                };
                if (current == null) return null;
                if (!current.victim().equals(initial.victim())) return current;
            }
        }
        return current;
    }
}
