package net.methanium.veiled.game.knowledge.information.domain;

import java.util.HashSet;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.knowledge.information.publicmodel.CandidateRoles;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicWorldQuery;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.session.state.GameSession;

final class LookoutDomains {
    private LookoutDomains() {}

    static InformationDomain forTarget(UUID observer, UUID target) {
        return new PublicLookoutDomain(observer, target);
    }

    private static final class PublicLookoutDomain extends InputInformationDomain {
        private final UUID observer;
        private final UUID target;
        private UUID cachedMatch;
        private PublicWorldQuery.Inputs cachedWorld;
        private LookoutInputs cached;

        private PublicLookoutDomain(UUID observer, UUID target) {
            this.observer = Objects.requireNonNull(observer);
            this.target = Objects.requireNonNull(target);
        }

        @Override
        protected ExactWork<DomainInputs> beginCapture(GameSession session, ObservationRequest request) {
            UUID match = session.matchId().value();
            var roles = CandidateRoles.ids(session).stream().map(id -> new LookoutInputs.RoleIdentity(
                id, session.content().role(id).team())).toList();
            return PublicWorldQuery.beginCapture(session, observer, java.util.Set.of()).then(world -> {
                if (match.equals(cachedMatch) && sameRoleConstraints(world, cachedWorld)) return ExactWork.completed(cached);
                return search(match, world, roles);
            });
        }

        private ExactWork<DomainInputs> search(UUID match, PublicWorldQuery.Inputs world,
                java.util.List<LookoutInputs.RoleIdentity> roles) {
            return new ExactWork<>() {
                private final HashSet<String> possible = new HashSet<>();
                private int index;
                private ExactWork<Boolean> query;
                private LookoutInputs result;

                @Override
                public boolean advance(ResolutionWorkBudget budget) {
                    if (result != null) return true;
                    while (index < roles.size()) {
                        String id = roles.get(index).id();
                        if (query == null) {
                            if (!budget.trySpend()) return false;
                            query = new PublicWorldQuery(world).role(target, role -> role.id().equals(id)).beginWork();
                        }
                        if (!query.advance(budget)) return false;
                        if (query.completedValue()) possible.add(id);
                        query = null;
                        index++;
                    }
                    result = new LookoutInputs(roles, possible);
                    cachedMatch = match;
                    cachedWorld = world;
                    cached = result;
                    return true;
                }

                @Override
                public DomainInputs completedValue() {
                    return Objects.requireNonNull(result, "Lookout capture is incomplete");
                }

                @Override
                public void cancel() {
                    if (query != null) query.cancel();
                }
            };
        }

        private static boolean sameRoleConstraints(PublicWorldQuery.Inputs current, PublicWorldQuery.Inputs previous) {
            return current.content() == previous.content()
                && current.configuration().equals(previous.configuration())
                && current.seats().equals(previous.seats())
                && current.apparentRole().equals(previous.apparentRole())
                && current.teammates().equals(previous.teammates())
                && current.absentClaims().equals(previous.absentClaims())
                && current.transitions().equals(previous.transitions())
                && current.registrationPool().equals(previous.registrationPool());
        }
    }
}
