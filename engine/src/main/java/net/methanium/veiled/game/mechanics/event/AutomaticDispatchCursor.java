package net.methanium.veiled.game.mechanics.event;

import java.util.List;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;

public interface AutomaticDispatchCursor {
    boolean hasNext();
    boolean evaluating();
    boolean advance(ResolutionWorkBudget budget);
    void cancel();
    default void step() {
        if (!advance(new ResolutionWorkBudget(Long.MAX_VALUE))) throw new IllegalStateException("Automatic dispatch did not finish");
    }
    List<AbilityResolution> completedResults();
    default List<AbilityResolution> evaluatedResults() { return completedResults(); }
    String position();
}
