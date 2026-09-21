package net.methanium.veiled.game.information.registration;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class RegistrationQueryScope {
    private final RegistrationService service;
    private final UUID observer;
    private final Map<UUID, RegistrationIdentity> cache = new HashMap<>();

    RegistrationQueryScope(RegistrationService service, UUID observer) {
        this.service = service;
        this.observer = observer;
    }

    public RegistrationIdentity resolve(UUID subject) {
        return cache.computeIfAbsent(subject, id -> service.resolveFresh(observer, id));
    }
}
