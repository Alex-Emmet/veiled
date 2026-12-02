package net.methanium.veiled.game.content.role.roster.search;

import java.util.List;
import java.util.Objects;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterScenario;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicRoleDomain;

public record PreparedPublicRoster(ContentCatalog content, RosterConfiguration configuration, int playerCount,
        PublicRoleDomain domain, RosterAnalysisService.Analysis analysis, List<RosterScenario> scenarios) {
    public PreparedPublicRoster {
        Objects.requireNonNull(content);
        Objects.requireNonNull(configuration);
        Objects.requireNonNull(domain);
        Objects.requireNonNull(analysis);
        scenarios = List.copyOf(scenarios);
    }

    public static PreparedPublicRoster capture(ContentCatalog content, RosterConfiguration configuration,
            int playerCount, RosterAnalysisService analysis) {
        return new PreparedPublicRoster(content, configuration, playerCount,
            PublicRoleDomain.capture(content, configuration), analysis.analyze(configuration, playerCount),
            analysis.publicScenarios(configuration, playerCount));
    }

    public void requireInputs(ContentCatalog content, RosterConfiguration configuration, int playerCount) {
        if (this.content != content || !this.configuration.equals(configuration) || this.playerCount != playerCount)
            throw new IllegalArgumentException("Prepared roster analysis does not match the session inputs");
    }
}
