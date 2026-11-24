package net.methanium.veiled.client.recap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import net.methanium.veiled.network.recap.RecapArchiveRow;
import net.methanium.veiled.network.recap.RecapArchiveSection;
import net.methanium.veiled.presentation.recap.model.MatchRecap;
import net.methanium.veiled.presentation.recap.model.RecapBounds;
import net.methanium.veiled.presentation.recap.model.RecapMessage;
import net.methanium.veiled.presentation.recap.model.RecapPlayer;
import net.methanium.veiled.presentation.recap.model.RecapRole;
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
            subtitles.add(new RecapSubtitle(subtitle.message(), List.of()));
        }

        var rows = new ArrayList<RecapRow>();
        for (var item : pages.window(RecapArchiveSection.TIMELINE)) {
            var row = (RecapArchiveRow.Timeline) item.value();
            rows.add(new RecapRow(row.rowId(), row.section(), row.sentence(), List.of(), Optional.empty(), List.of()));
        }
        var players = new ArrayList<RecapPlayer>();
        for (var item : pages.window(RecapArchiveSection.PLAYERS)) players.add(((RecapArchiveRow.Player) item.value()).value());
        var roles = new ArrayList<RecapRole>();
        for (var item : pages.window(RecapArchiveSection.ROLES)) roles.add(((RecapArchiveRow.Role) item.value()).value());
        var settings = new HashMap<String, String>();
        for (var item : pages.window(RecapArchiveSection.SETTINGS)) {
            var setting = (RecapArchiveRow.Setting) item.value();
            settings.put(setting.key(), setting.value());
        }
        return new MatchRecap(manifest.attempt().key().matchId(), manifest.attempt().revision(),
            new RecapBounds(manifest.outcomeFact(), manifest.terminalFact()), manifest.winner(), manifest.aborted(),
            players, new VictoryStory(title, subtitles, List.of()), rows, roles, settings);
    }
}
