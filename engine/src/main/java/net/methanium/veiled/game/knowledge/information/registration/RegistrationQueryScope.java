package net.methanium.veiled.game.knowledge.information.registration;

import net.methanium.veiled.game.session.random.*;

import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

public final class RegistrationQueryScope {
    private final RegistrationService service;
    private final UUID observer;
    private final RegistrationPurpose purpose;
    private final net.methanium.veiled.game.participant.player.GamePlayer replacement;
    private final net.methanium.veiled.game.session.random.GameRandom random;
    private final Map<UUID, RegistrationIdentity> cache = new HashMap<>();
    private final Map<UUID, RegistrationResolution> trace = new LinkedHashMap<>();

    RegistrationQueryScope(RegistrationService service, UUID observer, RegistrationPurpose purpose) {
        this(service, observer, purpose, null, service.session().random());
    }

    RegistrationQueryScope(RegistrationService service, UUID observer, RegistrationPurpose purpose,
            net.methanium.veiled.game.participant.player.GamePlayer replacement, net.methanium.veiled.game.session.random.GameRandom random) {
        this.service = service;
        this.observer = observer;
        this.purpose = purpose;
        this.replacement = replacement;
        this.random = random;
    }

    /**
     * Resolves one complete registration identity using the session's random source.
     * The result is cached within this query scope, so repeated checks of the subject
     * observe the same role, archetype and team. Independent scopes may resolve differently.
     */
    public RegistrationIdentity resolve(UUID subject) {
        RegistrationIdentity cached = cache.get(subject);
        if (cached != null) return cached;
        RegistrationIdentity chosen = random.choose(possibilities(subject));
        remember(subject, chosen);
        return chosen;
    }

    public List<RegistrationIdentity> possibilities(UUID subject) {
        RegistrationIdentity cached = cache.get(subject);
        if (cached != null) return List.of(cached);
        return replacement != null && replacement.id().equals(subject)
            ? service.possibilitiesFresh(observer, replacement, purpose) : service.possibilitiesFresh(observer, subject, purpose);
    }

    public Optional<RegistrationIdentity> resolveMatching(
            UUID subject, Predicate<RegistrationIdentity> requirement) {
        RegistrationIdentity cached = cache.get(subject);
        if (cached != null) return requirement.test(cached) ? Optional.of(cached) : Optional.empty();
        List<RegistrationIdentity> matching = possibilities(subject).stream().filter(requirement).toList();
        if (matching.isEmpty()) return Optional.empty();
        RegistrationIdentity chosen = random.choose(matching);
        remember(subject, chosen);
        return Optional.of(chosen);
    }

    private void remember(UUID subject, RegistrationIdentity chosen) {
        RegistrationIdentity actual = service.actualIdentity(subject);
        if (replacement != null && replacement.id().equals(subject)) actual = new RegistrationIdentity(
            replacement.role().definition().id(), replacement.effectiveTeam(), replacement.role().definition().archetype());
        cache.put(subject, chosen);
        var override = service.effects().override(subject, purpose).orElse(null);
        trace.put(subject, new RegistrationResolution(subject, actual, chosen, actual.roleId(), override, purpose));
    }

    public List<RegistrationResolution> trace() { return List.copyOf(trace.values()); }
}
