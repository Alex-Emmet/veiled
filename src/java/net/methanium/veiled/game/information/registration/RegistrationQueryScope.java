package net.methanium.veiled.game.information.registration;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

public final class RegistrationQueryScope {
    private final RegistrationService service;
    private final UUID observer;
    private final Map<UUID, RegistrationIdentity> cache = new HashMap<>();

    RegistrationQueryScope(RegistrationService service, UUID observer) {
        this.service = service;
        this.observer = observer;
    }

    public RegistrationIdentity resolve(UUID subject) {
        RegistrationIdentity cached = cache.get(subject);
        if (cached != null) return cached;
        RegistrationIdentity chosen = service.session().random().choose(possibilities(subject));
        cache.put(subject, chosen);
        return chosen;
    }

    public List<RegistrationIdentity> possibilities(UUID subject) {
        RegistrationIdentity cached = cache.get(subject);
        return cached == null ? service.possibilitiesFresh(observer, subject) : List.of(cached);
    }

    public Optional<RegistrationIdentity> resolveMatching(
            UUID subject, Predicate<RegistrationIdentity> requirement) {
        RegistrationIdentity cached = cache.get(subject);
        if (cached != null) return requirement.test(cached) ? Optional.of(cached) : Optional.empty();
        List<RegistrationIdentity> matching = possibilities(subject).stream().filter(requirement).toList();
        if (matching.isEmpty()) return Optional.empty();
        RegistrationIdentity chosen = service.session().random().choose(matching);
        cache.put(subject, chosen);
        return Optional.of(chosen);
    }
}
