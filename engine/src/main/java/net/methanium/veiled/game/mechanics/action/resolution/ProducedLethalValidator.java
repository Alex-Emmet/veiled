package net.methanium.veiled.game.mechanics.action.resolution;

import java.util.Set;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.contract.LethalProductionContract;
import net.methanium.veiled.game.knowledge.information.publicmodel.LethalDeclaration.Production;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;

public final class ProducedLethalValidator {
    private ProducedLethalValidator() {}

    public static void validate(ContentCatalog content, AbilityDefinition definition, ResolutionAccumulator effects) {
        if (content.lethalProductionContract() == LethalProductionContract.LEGACY_PERMISSIVE) return;

        String id = definition.id();
        if (content.abilities().get(id) != definition)
            throw new IllegalStateException("Unregistered effect definition: " + id);
        if (effects.hasUnclassifiedFact())
            throw new IllegalStateException("Unclassified fact emission: " + id);

        var declaration = content.publicLethalDeclarations().get(id);
        var declared = declaration == null ? Set.of(Production.NONE) : declaration.productions();
        var undeclared = effects.producedLethals();
        undeclared.removeAll(declared);
        if (undeclared.isEmpty()) return;

        var categories = undeclared.stream().map(production -> switch (production) {
            case DIRECT -> "direct lethal";
            case SCHEDULED -> "scheduled lethal";
            case EXECUTION -> "execution";
            case NONE -> throw new IllegalStateException("NONE is not a lethal effect");
        }).toList();
        throw new IllegalStateException("Undeclared " + String.join(", ", categories) + " effect: " + id);
    }
}
