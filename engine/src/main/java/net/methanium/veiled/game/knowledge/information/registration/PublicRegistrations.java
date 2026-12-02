package net.methanium.veiled.game.knowledge.information.registration;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;

public final class PublicRegistrations {
    private PublicRegistrations() {}

    public static Set<RegistrationIdentity> possibleRegistrations(RoleDefinition subject,
            Collection<RoleDefinition> publicRolePool) {
        var identities = List.of(new RegistrationIdentity(subject.id(), subject.team(), subject.archetype()));
        var pool = List.copyOf(publicRolePool);
        for (var binding : subject.registrationModifiers()) {
            identities = identities.stream().flatMap(identity -> binding.modifier().publicPossibilities(pool, identity).stream())
                .distinct().toList();
        }
        return Set.copyOf(identities);
    }
}
