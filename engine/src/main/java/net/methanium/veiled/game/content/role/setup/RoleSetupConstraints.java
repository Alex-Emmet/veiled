package net.methanium.veiled.game.content.role.setup;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.Optional;
import java.util.function.Predicate;

public final class RoleSetupConstraints {
    private RoleSetupConstraints() {}

    public static RoleSetupConstraint otherRegistrations(int minimum,
            Predicate<net.methanium.veiled.game.knowledge.information.registration.RegistrationIdentity> predicate) {
        return new RoleSetupConstraint() {
            @Override
            public Optional<String> validate(RoleSetupConstraintContext context) {
                var pool = context.configuration().possibleRoleIds().stream().map(context.content()::role).toList();
                long subjects = context.roster().selectedRoles().stream()
                    .filter(role -> !role.id().equals(context.actualOwner().id()))
                    .filter(role -> {
                        var identities = net.methanium.veiled.game.knowledge.information.registration.PublicRegistrations
                            .possibleRegistrations(role, pool);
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
                .filter(predicate).filter(role -> !context.roster().containsRole(role.id())).count();
            return absent >= minimum ? Optional.empty() : Optional.of("Not enough absent roles for "
                + description + ": " + absent
                + " available, " + minimum + " required.");
        };
    }

    public static RoleSetupConstraint otherRole(String description, Predicate<RoleDefinition> predicate) {
        return new RoleSetupConstraint() {
            @Override
            public Optional<String> validate(RoleSetupConstraintContext context) {
                boolean exists = context.roster().selectedRoles().stream()
                    .filter(role -> !role.id().equals(context.actualOwner().id()))
                    .anyMatch(predicate);
                return exists ? Optional.empty() : Optional.of(context.owner().id() + " requires " + description + ".");
            }

            @Override
            public boolean canComplete(RoleSetupConstraintContext context) {
                return validate(context).isEmpty();
            }
        };
    }

    public static boolean canAppearAs(RoleSetupConstraintContext context, RoleDefinition apparent) {
        if (context.roster().actualCounts().villagers() == 0 && apparent.abilityIds().stream()
                .map(context.content()::ability).anyMatch(ability -> ability.dysfunctionPolicy()
                    == net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.UNRELIABLE_INFORMATION)) return false;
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
