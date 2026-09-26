package net.methanium.veiled.game.information.registration;

import java.util.UUID;
import java.util.LinkedHashSet;
import java.util.List;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleModifierBinding;

public final class RegistrationService {
    private final GameSession session;

    public RegistrationService(GameSession session) { this.session = session; }

    public RegistrationQueryScope beginQuery(UUID observer) {
        return new RegistrationQueryScope(this, observer);
    }

    public RegistrationIdentity resolve(UUID observer, UUID subjectId) {
        return beginQuery(observer).resolve(subjectId);
    }

    List<RegistrationIdentity> possibilitiesFresh(UUID observer, UUID subjectId) {
        GamePlayer subject = session.player(subjectId);
        RoleDefinition role = subject.role().definition();
        List<RegistrationIdentity> identities = List.of(new RegistrationIdentity(role.id(), role.team(), role.archetype()));
        RegistrationContext context = new RegistrationContext(session, observer, subject);
        for (RoleModifierBinding<RegistrationModifier> binding : role.registrationModifiers()) {
            if (!binding.active(session, subject)) continue;
            var next = new LinkedHashSet<RegistrationIdentity>();
            for (RegistrationIdentity current : identities) {
                next.addAll(binding.modifier().possibilities(context, current));
            }
            identities = List.copyOf(next);
        }
        return identities;
    }

    RegistrationIdentity actualIdentity(UUID subjectId) {
        RoleDefinition role = session.player(subjectId).role().definition();
        return new RegistrationIdentity(role.id(), role.team(), role.archetype());
    }

    GameSession session() { return session; }
}
