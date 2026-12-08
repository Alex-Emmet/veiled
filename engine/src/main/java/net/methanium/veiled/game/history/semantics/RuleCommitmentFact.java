package net.methanium.veiled.game.history.semantics;

import java.util.Set;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.knowledge.information.publicmodel.LethalDeclaration.Production;

public interface RuleCommitmentFact extends HistoryFact {
    default Set<Production> lethalProductions() {
        return Set.of();
    }
}
