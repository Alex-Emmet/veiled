package net.methanium.veiled.game.event;

import java.util.List;
import net.methanium.veiled.game.action.AbilityResolution;

public interface AutomaticDispatchCursor {
    boolean hasNext();
    void step();
    List<AbilityResolution> completedResults();
    default List<AbilityResolution> evaluatedResults() { return completedResults(); }
    String position();
}
