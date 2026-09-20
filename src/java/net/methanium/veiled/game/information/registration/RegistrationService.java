package net.methanium.veiled.game.information.registration;

import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleDefinition;

public final class RegistrationService {
    private final GameSession session;

    public RegistrationService(GameSession session) { this.session = session; }

    public RegistrationIdentity resolve(UUID observer, UUID subjectId) {
        GamePlayer subject = session.player(subjectId);
        RoleDefinition role = subject.role().definition();
        RegistrationIdentity result = new RegistrationIdentity(role.id(), role.team(), role.archetype());
        RegistrationContext context = new RegistrationContext(session, observer, subject);
        for (RegistrationModifier modifier : role.registrationModifiers()) {
            result = modifier.modify(context, result);
        }
        return result;
    }
}
