package net.methanium.veiled.journal;

import java.util.Set;
import net.methanium.veiled.text.GameTerm;

public record NarrativeRoleDescription(String roleId, String identity, String description, Set<GameTerm> terminology) {
    public NarrativeRoleDescription { terminology = Set.copyOf(terminology); }
}
