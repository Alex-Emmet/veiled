package net.methanium.veiled.game.knowledge.information.registration;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import java.util.UUID;
import java.util.LinkedHashSet;
import java.util.List;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleModifierBinding;

public final class RegistrationService {
    private final GameSession session;
    private final RegistrationEffectService effects;

    public RegistrationService(GameSession session) {
        this.session = session;
        effects = new RegistrationEffectService(session);
    }

    public RegistrationQueryScope beginQuery(UUID observer) {
        return beginQuery(observer, RegistrationPurpose.INFORMATION);
    }

    public RegistrationQueryScope beginQuery(UUID observer, RegistrationPurpose purpose) {
        return new RegistrationQueryScope(this, observer, purpose);
    }

    public RegistrationQueryScope beginAcquisitionQuery(UUID observer, GamePlayer replacement,
            net.methanium.veiled.game.session.random.GameRandom random) {
        return new RegistrationQueryScope(this, observer, RegistrationPurpose.INFORMATION, replacement, random);
    }

    public RegistrationEffectService effects() { return effects; }

    public RegistrationIdentity resolve(UUID observer, UUID subjectId) {
        return beginQuery(observer).resolve(subjectId);
    }

    List<RegistrationIdentity> possibilitiesFresh(UUID observer, UUID subjectId, RegistrationPurpose purpose) {
        return possibilitiesFresh(observer, session.player(subjectId), purpose);
    }

    List<RegistrationIdentity> possibilitiesFresh(UUID observer, GamePlayer subject, RegistrationPurpose purpose) {
        RoleDefinition role = subject.role().definition();
        var registeredRole = role.id().equals("mummer") ? subject.role().apparentDefinition() : role;
        List<RegistrationIdentity> identities = List.of(new RegistrationIdentity(registeredRole.id(),
            registeredRole == role ? subject.effectiveTeam() : registeredRole.team(), registeredRole.archetype()));
        if (net.methanium.veiled.game.content.role.definition.RoleFamilies.GOON.contains(role.id()))
            identities = List.of(new RegistrationIdentity("goon", subject.effectiveTeam(),
                net.methanium.veiled.game.content.role.definition.RoleArchetype.NEUTRAL));
        RegistrationContext context = new RegistrationContext(session, observer, subject);
        for (RoleModifierBinding<RegistrationModifier> binding : subject.role().functionalDefinition().registrationModifiers()) {
            if (!binding.active(session, subject)) continue;
            var next = new LinkedHashSet<RegistrationIdentity>();
            for (RegistrationIdentity current : identities) {
                next.addAll(binding.modifier().possibilities(context, current));
            }
            identities = List.copyOf(next);
        }
        return effects.override(subject.id(), purpose).map(effect -> List.of(effect.identity())).orElse(identities);
    }

    RegistrationIdentity actualIdentity(UUID subjectId) {
        RoleDefinition role = session.player(subjectId).role().definition();
        return new RegistrationIdentity(role.id(), session.player(subjectId).effectiveTeam(), role.archetype());
    }

    GameSession session() { return session; }
}
