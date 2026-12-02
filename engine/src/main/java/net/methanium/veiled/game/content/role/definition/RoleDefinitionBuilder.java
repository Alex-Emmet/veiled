package net.methanium.veiled.game.content.role.definition;

import java.util.List;
import java.util.Objects;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;

public final class RoleDefinitionBuilder {
    private final String id;
    private RoleIdentitySpec identity;
    private List<String> abilities = List.of();
    private RoleSetupSpec setup = new RoleSetupSpec(RosterModifiers.NONE, RoleSetupHooks.NONE, List.of());
    private RoleModifierSpec modifiers = RoleModifierSpec.none();
    private RoleVictorySpec victory = new RoleVictorySpec(List.of(), List.of());

    RoleDefinitionBuilder(String id) { this.id = Objects.requireNonNull(id); }
    public RoleDefinitionBuilder identity(RoleIdentitySpec identity) { this.identity = identity; return this; }
    public RoleDefinitionBuilder abilities(List<String> abilities) { this.abilities = List.copyOf(abilities); return this; }
    public RoleDefinitionBuilder setup(RoleSetupSpec setup) { this.setup = setup; return this; }
    public RoleDefinitionBuilder modifiers(RoleModifierSpec modifiers) { this.modifiers = modifiers; return this; }
    public RoleDefinitionBuilder victory(RoleVictorySpec victory) { this.victory = victory; return this; }
    public RoleDefinition build() {
        var i = Objects.requireNonNull(identity);
        var s = Objects.requireNonNull(setup);
        var m = Objects.requireNonNull(modifiers);
        var v = Objects.requireNonNull(victory);
        return new RoleDefinition(id, i, abilities, s, m, v);
    }
}
