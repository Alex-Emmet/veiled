package net.methanium.veiled.game.information.registration;

import java.util.UUID;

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

    RegistrationIdentity resolveFresh(UUID observer, UUID subjectId) {
        GamePlayer subject = session.player(subjectId);
        RoleDefinition role = subject.role().definition();
        RegistrationIdentity result = new RegistrationIdentity(role.id(), role.team(), role.archetype());
        RegistrationContext context = new RegistrationContext(session, observer, subject);
        for (RoleModifierBinding<RegistrationModifier> binding : role.registrationModifiers()) {
            if (binding.active(session, subject)) result = binding.modifier().modify(context, result);
        }
        return result;
    }
}
