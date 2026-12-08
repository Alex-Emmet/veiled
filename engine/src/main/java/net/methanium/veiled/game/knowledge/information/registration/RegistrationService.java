package net.methanium.veiled.game.knowledge.information.registration;

import java.util.UUID;
import java.util.LinkedHashSet;
import java.util.List;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;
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
        RegistrationContext context = new RegistrationContext(session, observer, subject);
        var base = session.content().ruleContributions().registrationBase(subject.role().definition().id());
        List<RegistrationIdentity> identities = List.of(base.identity(context));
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
        var subject = session.player(subjectId);
        var role = subject.role().definition();
        return new RegistrationIdentity(role.id(), subject.effectiveTeam(), role.archetype());
    }

    GameSession session() { return session; }
}
