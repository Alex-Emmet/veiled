package net.methanium.veiled.game.content.core.roles.policies;

import java.util.HashMap;
import java.util.Map;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleFamilies;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationBaseRule;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationIdentity;

public final class CoreRegistrationBases {
    private CoreRegistrationBases() {}

    public static Map<String, RegistrationBaseRule> declarations() {
        Map<String, RegistrationBaseRule> rules = new HashMap<>();
        rules.put("mummer", context -> {
            var subject = context.subject();
            var apparent = subject.role().apparentDefinition();
            return new RegistrationIdentity(apparent.id(),
                apparent == subject.role().definition() ? subject.effectiveTeam() : apparent.team(), apparent.archetype());
        });
        for (String id : RoleFamilies.GOON) {
            rules.put(id, context -> new RegistrationIdentity("goon", context.subject().effectiveTeam(), RoleArchetype.NEUTRAL));
        }
        return Map.copyOf(rules);
    }
}
