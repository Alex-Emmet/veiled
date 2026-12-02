package net.methanium.veiled.network.recap;

import java.util.OptionalLong;
import java.util.UUID;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.history.role.HistoricalIdentity;
import net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement;
import net.methanium.veiled.game.knowledge.presentation.PublicDeclaration;
import net.methanium.veiled.network.view.gameplay.publicview.PublicActionView;
import net.methanium.veiled.presentation.recap.model.BallotVoterView;
import net.methanium.veiled.presentation.recap.model.RecapBounds;
import net.methanium.veiled.presentation.recap.model.RecapMessage;
import net.methanium.veiled.presentation.recap.model.RecapPlayer;
import net.methanium.veiled.presentation.recap.model.RecapRole;
import net.methanium.veiled.presentation.recap.model.RecapSectionId;
import net.methanium.veiled.presentation.recap.model.ResultContribution;
import net.methanium.veiled.presentation.recap.model.ResultEdge;

public sealed interface RecapArchiveRow {
    record Metadata(UUID matchId, long revision, RecapBounds bounds, Team winningTeam, boolean aborted)
        implements RecapArchiveRow {}

    record Player(RecapPlayer value) implements RecapArchiveRow {}
    record Role(RecapRole value) implements RecapArchiveRow {}
    record Setting(String key, String value) implements RecapArchiveRow {}
    record Glossary(String id, String nameKey, String descriptionKey) implements RecapArchiveRow {}
    record Title(RecapMessage message) implements RecapArchiveRow {}
    record Subtitle(int index, RecapMessage message) implements RecapArchiveRow {}
    record SubtitleEvidence(int subtitleIndex, long factId) implements RecapArchiveRow {}
    record EndingRule(String ruleId) implements RecapArchiveRow {}

    record Contribution(long eventId, String presentationId, ResultContribution.Kind kind, HistoricalIdentity actor)
        implements RecapArchiveRow {}

    record ContributionSubject(long eventId, HistoricalIdentity subject) implements RecapArchiveRow {}
    record ContributionEvidence(long eventId, long factId) implements RecapArchiveRow {}
    record Edge(ResultEdge value) implements RecapArchiveRow {}
    record TitlePlan(String templateId) implements RecapArchiveRow {}
    record TitlePlanContribution(long eventId) implements RecapArchiveRow {}
    record TitlePlanEndingRule(String ruleId) implements RecapArchiveRow {}
    record TitlePlanEvidence(long factId) implements RecapArchiveRow {}

    record Timeline(long rowId, RecapSectionId section, RecapMessage sentence, OptionalLong nominationId,
            boolean hasDetails, boolean hasEvidence)
        implements RecapArchiveRow {}

    record TimelineDetail(long rowId, RecapMessage message) implements RecapArchiveRow {}
    record TimelineEvidence(long rowId, long factId) implements RecapArchiveRow {}
    record BallotVoter(long rowId, int voterIndex, BallotVoterView value) implements RecapArchiveRow {}
    record BallotReason(long rowId, int voterIndex, RecapMessage message) implements RecapArchiveRow {}
    record PublicAction(PublicActionView value) implements RecapArchiveRow {}
    record Declaration(PublicDeclaration value) implements RecapArchiveRow {}
    record Death(PublicDeathAnnouncement value) implements RecapArchiveRow {}
}
