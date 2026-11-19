package net.methanium.veiled.presentation.journal.model;

import java.util.Set;
import net.methanium.veiled.presentation.text.GameTerm;

public record NarrativeRoleDescription(String roleId, String identity, String description, Set<GameTerm> terminology) {
    public NarrativeRoleDescription { terminology = Set.copyOf(terminology); }
}
