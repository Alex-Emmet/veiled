package net.methanium.veiled.game.knowledge.information.registration;

import java.util.List;

@FunctionalInterface
public interface RegistrationModifier {
    List<RegistrationIdentity> possibilities(RegistrationContext context, RegistrationIdentity current);

    default List<RegistrationIdentity> publicPossibilities(List<net.methanium.veiled.game.content.role.definition.RoleDefinition> pool,
            RegistrationIdentity current) {
        throw new UnsupportedOperationException("Registration modifiers must declare their public possibilities");
    }

    static RegistrationModifier alternatives(java.util.function.Predicate<net.methanium.veiled.game.content.role.definition.RoleDefinition> predicate) {
        return new RegistrationModifier() {
            @Override
            public List<RegistrationIdentity> possibilities(RegistrationContext context, RegistrationIdentity current) {
                return publicPossibilities(context.session().possibleRoleIds().stream()
                    .map(context.session().content()::role).toList(), current);
            }

            @Override
            public List<RegistrationIdentity> publicPossibilities(List<net.methanium.veiled.game.content.role.definition.RoleDefinition> pool,
                    RegistrationIdentity current) {
                var values = new java.util.LinkedHashSet<RegistrationIdentity>();
                values.add(current);
                pool.stream().filter(predicate).map(role -> new RegistrationIdentity(role.id(), role.team(), role.archetype()))
                    .forEach(values::add);
                return List.copyOf(values);
            }
        };
    }
}
