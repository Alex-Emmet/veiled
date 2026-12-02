package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicWorldQuery;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

// Lets content providers outside this package supply an immutable record recipe with semantic equality.
public record WorldRecipeInputs(PublicWorldQuery.Inputs world, Recipe recipe) implements DomainInputs {
    public interface Recipe {
        ExactWork<List<InformationValue>> beginEnumeration(PublicWorldQuery.Inputs world);

        default ExactWork<Void> beginVisit(PublicWorldQuery.Inputs world,
                Function<InformationValue, ExactWork<Void>> visitor) {
            return beginEnumeration(world).then(values -> DomainSearch.visit(values.iterator(), visitor));
        }

        default ExactWork<Void> beginVisit(PublicWorldQuery.Inputs world, InformationCandidateStore store,
                Function<InformationValue, ExactWork<Void>> visitor) {
            return beginVisit(world, visitor);
        }
    }

    public WorldRecipeInputs {
        Objects.requireNonNull(world);
        Objects.requireNonNull(recipe);
    }

    @Override
    public ExactWork<List<InformationValue>> beginEnumeration() {
        return recipe.beginEnumeration(world);
    }

    @Override
    public ExactWork<Void> beginVisit(Function<InformationValue, ExactWork<Void>> visitor) {
        return recipe.beginVisit(world, visitor);
    }

    @Override
    public ExactWork<Void> beginVisit(InformationCandidateStore store,
            Function<InformationValue, ExactWork<Void>> visitor) {
        return recipe.beginVisit(world, store, visitor);
    }
}
