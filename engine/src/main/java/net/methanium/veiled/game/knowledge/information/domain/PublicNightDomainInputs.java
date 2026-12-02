package net.methanium.veiled.game.knowledge.information.domain;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicLethalPolicy;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicNightInputs;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicWorldQuery;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;

public record PublicNightDomainInputs(PublicNightInputs night, PublicWorldQuery.Inputs world,
        PublicLethalPolicy.Grants grants) implements DomainInputs {
    private record Contribution(UUID source, RoleDefinition initialRole, RoleDefinition attackingRole,
            PublicLethalPolicy.Contribution effect, UUID retiredSource) {
        boolean competesWith(Contribution other) {
            if (effect.roleRound() != other.effect.roleRound()) return false;
            if (source.equals(other.retiredSource) || other.source.equals(retiredSource)) return true;
            return source.equals(other.source) && (!initialRole.id().equals(other.initialRole.id())
                || effect.budgetKey().equals(other.effect.budgetKey()));
        }
    }

    @Override
    public ExactWork<List<InformationValue>> beginEnumeration() {
        if (night.victims().isEmpty()) return ExactWork.completed(List.of(InformationValue.yesNo(false)));
        if (world.content().publicLethalDeclarations().isEmpty())
            throw new IllegalStateException("Coroner requires public lethal policies in this content catalog");
        return new Search();
    }

    private final class Search implements ExactWork<List<InformationValue>> {
        private record Frame(Set<UUID> remaining, List<Contribution> chosen, Iterator<Contribution> options) {}
        private final Map<UUID, List<Contribution>> byVictim = new LinkedHashMap<>();
        private final ArrayDeque<Frame> stack = new ArrayDeque<>();
        private final List<InformationValue> result = new ArrayList<>();
        private final List<RoleDefinition> roles;
        private Iterator<PublicLethalPolicy.Contribution> policyOptions = List.<PublicLethalPolicy.Contribution>of().iterator();
        private Iterator<String> abilities = List.<String>of().iterator();
        private Iterator<PublicLethalPolicy.GrantedAttack> grantsForRole = List.<PublicLethalPolicy.GrantedAttack>of().iterator();
        private RoleDefinition role;
        private RoleDefinition attackingRole;
        private UUID retiredSource;
        private int seat;
        private int roleIndex;
        private boolean contributionsReady;
        private boolean requireGood;
        private boolean complete;
        private boolean cancelled;
        private PublicWorldQuery.Cursor legalWorld;

        private Search() {
            roles = world.configuration().possibleRoleIds().stream().sorted().map(world.content()::role).toList();
        }

        @Override
        public boolean advance(ResolutionWorkBudget budget) {
            if (cancelled) throw new IllegalStateException("Cancelled public lethal search");
            while (!complete && budget.trySpend()) {
                if (!contributionsReady) gather();
                else if (legalWorld != null) checkWorld();
                else if (stack.isEmpty()) finishSide(false);
                else visit();
            }
            return complete;
        }

        @Override
        public List<InformationValue> completedValue() {
            if (!complete) throw new IllegalStateException("Public lethal search is incomplete");
            return List.copyOf(result);
        }

        @Override
        public void cancel() {
            cancelled = true;
            byVictim.clear();
            stack.clear();
            legalWorld = null;
        }

        private void gather() {
            if (seat == night.seats().size()) {
                contributionsReady = true;
                initializeSide();
                return;
            }
            UUID source = night.seats().get(seat);
            if (policyOptions.hasNext()) {
                var effect = policyOptions.next();
                var contribution = new Contribution(source, role, attackingRole, effect, retiredSource);
                for (UUID victim : effect.victims())
                    byVictim.computeIfAbsent(victim, ignored -> new ArrayList<>()).add(contribution);
            } else if (abilities.hasNext()) {
                String ability = abilities.next();
                var declaration = world.content().publicLethalDeclarations().get(ability);
                if (declaration != null && declaration.policy() != null) {
                    attackingRole = role;
                    retiredSource = null;
                    policyOptions = declaration.policy().contributions(night, source).iterator();
                }
            } else if (grantsForRole.hasNext()) {
                var grant = grantsForRole.next();
                attackingRole = grant.attackingRole();
                retiredSource = grant.retiredSource();
                policyOptions = grant.policy().contributions(night, source)
                    .map(effect -> effect.requiring(grant.prerequisites())).iterator();
            } else if (roleIndex < roles.size()) {
                role = roles.get(roleIndex++);
                abilities = role.abilityIds().iterator();
                grantsForRole = grants.attacks(night, source, role).iterator();
            } else {
                seat++;
                roleIndex = 0;
            }
        }

        private void initializeSide() {
            stack.clear();
            var victims = new LinkedHashSet<>(night.seats().stream().filter(night.victims()::contains).toList());
            addFrame(victims, List.of());
        }

        private void addFrame(Set<UUID> remaining, List<Contribution> chosen) {
            var first = remaining.iterator().next();
            stack.addFirst(new Frame(remaining, chosen, byVictim.getOrDefault(first, List.of()).iterator()));
        }

        private void visit() {
            var frame = stack.getFirst();
            if (!frame.options().hasNext()) {
                stack.removeFirst();
                return;
            }

            var contribution = frame.options().next();
            if (!requireGood && contribution.attackingRole().team() == Team.GOOD
                    || frame.chosen().stream().anyMatch(contribution::competesWith)) return;

            var remaining = new LinkedHashSet<>(frame.remaining());
            remaining.removeAll(contribution.effect().victims());
            var chosen = new ArrayList<>(frame.chosen());
            chosen.add(contribution);
            if (remaining.isEmpty()) legalWorld = legal(chosen);
            else addFrame(remaining, chosen);
        }

        private void checkWorld() {
            if (!legalWorld.step()) return;
            boolean possible = legalWorld.possible();
            legalWorld = null;
            if (possible) finishSide(true);
        }

        private void finishSide(boolean found) {
            if (found) result.add(InformationValue.yesNo(requireGood));
            if (requireGood) {
                complete = true;
                stack.clear();
            } else {
                requireGood = true;
                initializeSide();
            }
        }

        private PublicWorldQuery.Cursor legal(List<Contribution> chosen) {
            if (requireGood && chosen.stream().noneMatch(contribution -> contribution.attackingRole().team() == Team.GOOD)) return null;
            var query = new PublicWorldQuery(world);
            for (var contribution : chosen) {
                var effect = contribution.effect();
                query.roleBeforeNight(contribution.source(), effect.roleRound(), role -> role.id().equals(contribution.initialRole().id()));
                for (var requirement : effect.requirements())
                    query.somePlayerBeforeNight(requirement.witnesses(), effect.roleRound(), requirement.role());
                if (effect.instigatorVictim() != null && chosen.stream().noneMatch(kill ->
                        kill.attackingRole().archetype() == RoleArchetype.INSTIGATOR && kill.effect().victims().contains(effect.instigatorVictim())))
                    return null;
            }
            if (!requireGood) {
                night.moonchildChoices().forEach((actor, target) -> {
                    if (night.victims().contains(target)) {
                        query.roleBeforeNight(actor, role -> role.abilityIds().contains("moonchild_choice"));
                        query.roleBeforeNight(target, role -> role.team() != Team.GOOD);
                    }
                });
            }
            return query.begin();
        }
    }
}
