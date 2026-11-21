package net.methanium.veiled.game.knowledge.information.publicmodel;

import java.util.Set;

public record LethalDeclaration(Set<Production> productions, PublicLethalPolicy policy, String excludedBoundary) {
    public enum Production {
        DIRECT, SCHEDULED, EXECUTION, NONE
    }

    public LethalDeclaration(Production production, PublicLethalPolicy policy, String excludedBoundary) {
        this(Set.of(production), policy, excludedBoundary);
    }

    public LethalDeclaration {
        productions = Set.copyOf(productions);
        if (productions.isEmpty() || productions.contains(Production.NONE) && productions.size() > 1)
            throw new IllegalArgumentException("Invalid lethal production families");
        if ((policy == null) != (excludedBoundary != null && !excludedBoundary.isBlank()))
            throw new IllegalArgumentException("A lethal declaration needs a public policy or an excluded boundary");
    }
}
