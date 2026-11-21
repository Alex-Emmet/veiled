package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import java.util.Objects;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicWorldQuery;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

// Lets content providers outside this package supply an immutable record recipe with semantic equality.
public record WorldRecipeInputs(PublicWorldQuery.Inputs world, Recipe recipe) implements DomainInputs {
    public interface Recipe {
        ExactWork<List<InformationValue>> beginEnumeration(PublicWorldQuery.Inputs world);
    }

    public WorldRecipeInputs {
        Objects.requireNonNull(world);
        Objects.requireNonNull(recipe);
    }

    @Override
    public ExactWork<List<InformationValue>> beginEnumeration() {
        return recipe.beginEnumeration(world);
    }
}
