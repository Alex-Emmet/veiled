package net.methanium.veiled.game.content.role.synergy;

import java.util.List;
import java.util.Locale;

public record RoleSynergyIssue(String roleId, String mechanicId, RoleSynergyKind kind,
        SynergyCertainty certainty, List<String> arguments) {
    public RoleSynergyIssue {
        arguments = List.copyOf(arguments);
        if (arguments.isEmpty() || !arguments.getFirst().equals(roleId))
            throw new IllegalArgumentException("The affected role must be the first argument");
    }

    public RoleSynergyIssue(String roleId, String mechanicId, RoleSynergyKind kind, SynergyCertainty certainty) {
        this(roleId, mechanicId, kind, certainty, List.of(roleId));
    }

    public String code() {
        return "roster.synergy." + mechanicId + "." + kind.name().toLowerCase(Locale.ROOT)
            + "." + certainty.name().toLowerCase(Locale.ROOT);
    }
}
