package net.methanium.veiled.game.content.role.definition;

import java.util.List;
import net.methanium.veiled.game.content.role.roster.model.RosterModifier;
import net.methanium.veiled.game.content.role.setup.RoleSetupConstraint;
import net.methanium.veiled.game.content.role.setup.RoleSetupHook;

public record RoleSetupSpec(RosterModifier rosterModifier, RoleSetupHook hook, List<RoleSetupConstraint> constraints,
        List<PublicRoleExpansion> publicExpansions) {
    public RoleSetupSpec(RosterModifier rosterModifier, RoleSetupHook hook, List<RoleSetupConstraint> constraints) {
        this(rosterModifier, hook, constraints, List.of());
    }

    public RoleSetupSpec {
        constraints = List.copyOf(constraints);
        publicExpansions = List.copyOf(publicExpansions);
        if (hook == null) hook = net.methanium.veiled.game.content.role.setup.RoleSetupHooks.NONE;
    }
}
