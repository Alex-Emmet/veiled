package net.methanium.veiled.presentation.journal.render;

import java.util.UUID;
import net.methanium.veiled.game.history.meeting.QualificationBlockRecord;

public final class QualificationNarrativeFormatter {
    private QualificationNarrativeFormatter() {}

    public static String describeBlock(JournalFormatter format, QualificationBlockRecord block, UUID nominee) {
        return switch (block.ruleId()) {
            case "advocate_requires_base_yes" -> format.player(block.sourceActor())
                + "'s Advocate protection blocked " + format.player(nominee)
                + " from qualifying because " + format.player(block.sourceActor())
                + " did not cast the required valid base YES vote.";
            default -> throw new IllegalStateException("No narrative representation for qualification rule "
                + block.ruleId());
        };
    }
}
