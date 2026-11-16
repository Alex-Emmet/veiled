package net.methanium.veiled.game.win;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.history.RecordedFact;

@FunctionalInterface
public interface WinEvidenceProvider {
    record Context(GameSession session, WinClaim claim, List<RecordedFact<?>> facts, Contribution committed) {}
    record Contribution(UUID target, String namedRole, Long quantity, List<Long> supportingFacts) {
        public Contribution { supportingFacts = List.copyOf(supportingFacts); }
    }
    Contribution evidence(Context context);
}
