package net.methanium.veiled.game.mechanics.event;

import java.util.List;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;

public interface AutomaticDispatchCursor {
    boolean hasNext();
    void step();
    List<AbilityResolution> completedResults();
    default List<AbilityResolution> evaluatedResults() { return completedResults(); }
    String position();
}
