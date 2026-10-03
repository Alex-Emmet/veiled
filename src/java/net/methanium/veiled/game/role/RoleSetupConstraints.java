package net.methanium.veiled.game.role;

import java.util.Optional;
import java.util.function.Predicate;

public final class RoleSetupConstraints {
    private RoleSetupConstraints() {}

    public static RoleSetupConstraint alternativeSubjects(int amount) {
        return new RoleSetupConstraint() {
            @Override
            public Optional<String> validate(RoleSetupConstraintContext context) {
                return context.roster().actualCounts().total() > amount + 1 ? Optional.empty()
                    : Optional.of(context.owner().id() + " requires at least " + (amount + 2)
                        + " players so its starting subject set has an alternative.");
            }

            @Override
            public boolean canComplete(RoleSetupConstraintContext context) {
                return validate(context).isEmpty();
            }
        };
    }

    public static RoleSetupConstraint otherRegistrations(int minimum,
            Predicate<net.methanium.veiled.game.information.registration.RegistrationIdentity> predicate) {
        return new RoleSetupConstraint() {
            @Override
            public Optional<String> validate(RoleSetupConstraintContext context) {
                var pool = context.configuration().possibleRoleIds().stream().map(context.content()::role).toList();
                long subjects = context.roster().selectedRoles().stream()
                    .filter(role -> !role.id().equals(context.actualOwner().id()))
                    .filter(role -> {
                        var identities = java.util.List.of(new net.methanium.veiled.game.information.registration.RegistrationIdentity(
                            role.id(), role.team(), role.archetype()));
                        for (var binding : role.registrationModifiers()) {
                            identities = identities.stream().flatMap(identity -> binding.modifier().publicPossibilities(pool, identity).stream())
                                .distinct().toList();
                        }
                        return !identities.isEmpty() && identities.stream().allMatch(predicate);
                    }).count();
                return subjects >= minimum ? Optional.empty() : Optional.of(context.owner().id()
                    + " requires at least " + minimum + " other guaranteed starting registration subjects.");
            }

            @Override
            public boolean canComplete(RoleSetupConstraintContext context) {
                return validate(context).isEmpty();
            }
        };
    }

    public static RoleSetupConstraint absentClaims(String description, int minimum, Predicate<RoleDefinition> predicate) {
        return context -> {
            long absent = context.configuration().possibleRoleIds().stream().map(context.content()::role)
                .filter(predicate).filter(role -> !context.roster().containsRole(role.id())).count()
                - context.reservedVillagerClaims();
            return absent >= minimum ? Optional.empty() : Optional.of("Not enough absent roles for "
                + description + ": " + absent
                + " available after reserving apparent identities, " + minimum + " required.");
        };
    }

    public static boolean canAppearAs(RoleSetupConstraintContext context, RoleDefinition apparent) {
        if (context.roster().actualCounts().villagers() == 0 && apparent.abilityIds().stream()
                .map(context.content()::ability).anyMatch(ability -> ability.dysfunctionPolicy()
                    == net.methanium.veiled.game.ability.DysfunctionPolicy.UNRELIABLE_INFORMATION)) return false;
        var apparentContext = context.forApparent(apparent);
        return apparent.setupConstraints().stream().allMatch(constraint -> constraint.validate(apparentContext).isEmpty());
    }

    public static RoleSetupConstraint apparentVillager() {
        return context -> context.configuration().possibleRoleIds().stream().map(context.content()::role)
            .filter(role -> role.archetype() == RoleArchetype.VILLAGER && !context.roster().containsRole(role.id()))
            .anyMatch(role -> canAppearAs(context, role)) ? Optional.empty()
            : Optional.of(context.owner().id() + " has no absent Villager role with a legal apparent starting state.");
    }
}
