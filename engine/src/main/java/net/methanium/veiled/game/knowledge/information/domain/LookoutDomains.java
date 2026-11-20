package net.methanium.veiled.game.knowledge.information.domain;

import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import net.methanium.veiled.game.knowledge.information.publicmodel.CandidateRoles;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicWorldQuery;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.session.state.GameSession;

final class LookoutDomains {
    private LookoutDomains() {}

    static InformationDomain forTarget(UUID observer, UUID target) {
        return new PublicLookoutDomain(observer, target);
    }

    private static final class PublicLookoutDomain extends InputInformationDomain {
        private final UUID observer;
        private final UUID target;

        private PublicLookoutDomain(UUID observer, UUID target) {
            this.observer = Objects.requireNonNull(observer);
            this.target = Objects.requireNonNull(target);
        }

        @Override
        protected DomainInputs capture(GameSession session, ObservationRequest request) {
            var ids = CandidateRoles.ids(session);
            var possible = ids.stream().filter(id -> new PublicWorldQuery(session, observer)
                .role(target, role -> role.id().equals(id)).possible())
                .collect(Collectors.toUnmodifiableSet());
            var roles = ids.stream().map(id -> new LookoutInputs.RoleIdentity(
                id, session.content().role(id).team())).toList();
            return new LookoutInputs(roles, possible);
        }
    }
}
