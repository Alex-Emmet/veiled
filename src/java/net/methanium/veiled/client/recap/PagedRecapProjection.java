package net.methanium.veiled.client.recap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import net.methanium.veiled.network.recap.RecapArchiveRow;
import net.methanium.veiled.network.recap.RecapArchiveSection;
import net.methanium.veiled.presentation.recap.model.BallotTooltipView;
import net.methanium.veiled.presentation.recap.model.BallotVoterView;
import net.methanium.veiled.presentation.recap.model.MatchRecap;
import net.methanium.veiled.presentation.recap.model.RecapBounds;
import net.methanium.veiled.presentation.recap.model.RecapMessage;
import net.methanium.veiled.presentation.recap.model.RecapRow;
import net.methanium.veiled.presentation.recap.model.RecapSubtitle;
import net.methanium.veiled.presentation.recap.model.VictoryStory;

final class PagedRecapProjection {
    private PagedRecapProjection() {}

    static MatchRecap project(ClientRecapPageSession<RecapArchiveRow> pages) {
        var manifest = pages.manifest();
        RecapMessage title = pages.window(RecapArchiveSection.TITLE).stream().findFirst()
            .map(row -> ((RecapArchiveRow.Title) row.value()).message())
            .orElseGet(() -> RecapMessage.of("result.veiled.details_pending"));
        var subtitles = new ArrayList<RecapSubtitle>();
        for (var item : pages.window(RecapArchiveSection.SUBTITLES)) {
            var subtitle = (RecapArchiveRow.Subtitle) item.value();
            String id = Integer.toString(subtitle.index());
            pages.reference(RecapArchiveSection.SUBTITLE_EVIDENCE, id);
            var evidence = pages.resolved(RecapArchiveSection.SUBTITLE_EVIDENCE, id).stream()
                .map(row -> ((RecapArchiveRow.SubtitleEvidence) row.value()).factId()).toList();
            subtitles.add(new RecapSubtitle(subtitle.message(), evidence));
        }
        var rules = pages.window(RecapArchiveSection.ENDING_RULES).stream()
            .map(row -> ((RecapArchiveRow.EndingRule) row.value()).ruleId()).toList();

        var rows = new ArrayList<RecapRow>();
        for (var item : pages.window(RecapArchiveSection.TIMELINE)) {
            rows.add(projectTimeline(pages, (RecapArchiveRow.Timeline) item.value()));
        }
        var players = pages.window(RecapArchiveSection.PLAYERS).stream()
            .map(row -> ((RecapArchiveRow.Player) row.value()).value()).toList();
        var roles = pages.window(RecapArchiveSection.ROLES).stream()
            .map(row -> ((RecapArchiveRow.Role) row.value()).value()).toList();
        var settings = new HashMap<String, String>();
        for (var item : pages.window(RecapArchiveSection.SETTINGS)) {
            var setting = (RecapArchiveRow.Setting) item.value();
            settings.put(setting.key(), setting.value());
        }
        return new MatchRecap(manifest.attempt().key().matchId(), manifest.attempt().revision(),
            new RecapBounds(manifest.evaluatedAfterFact(), manifest.terminalFact()), manifest.winner(), manifest.aborted(),
            players, new VictoryStory(title, subtitles, rules), rows, roles, settings);
    }

    private static RecapRow projectTimeline(ClientRecapPageSession<RecapArchiveRow> pages, RecapArchiveRow.Timeline row) {
        String id = Long.toString(row.rowId());
        var details = pages.resolved(RecapArchiveSection.TIMELINE_DETAILS, id).stream()
            .map(item -> ((RecapArchiveRow.TimelineDetail) item.value()).message()).toList();
        var evidence = pages.resolved(RecapArchiveSection.TIMELINE_EVIDENCE, id).stream()
            .map(item -> ((RecapArchiveRow.TimelineEvidence) item.value()).factId()).toList();
        Optional<BallotTooltipView> ballot = Optional.empty();
        var voters = pages.resolved(RecapArchiveSection.BALLOT_VOTERS, id);
        if (row.nominationId().isPresent() && !voters.isEmpty()) {
            var reasons = new HashMap<Integer, List<RecapMessage>>();
            for (var item : pages.resolved(RecapArchiveSection.BALLOT_REASONS, id)) {
                var reason = (RecapArchiveRow.BallotReason) item.value();
                reasons.computeIfAbsent(reason.voterIndex(), ignored -> new ArrayList<>()).add(reason.message());
            }
            var entries = new ArrayList<BallotVoterView>();
            for (var item : voters) {
                var indexed = (RecapArchiveRow.BallotVoter) item.value();
                var voter = indexed.value();
                entries.add(new BallotVoterView(voter.player(), voter.status(), voter.shown(), voter.counted(),
                    reasons.getOrDefault(indexed.voterIndex(), List.of())));
            }
            ballot = Optional.of(new BallotTooltipView(row.nominationId().getAsLong(), entries));
        }
        return new RecapRow(row.rowId(), row.section(), row.sentence(), details, ballot, evidence);
    }
}
