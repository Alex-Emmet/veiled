package net.methanium.veiled.network;

import java.util.Comparator;
import java.util.List;
import java.util.Collection;
import java.util.TreeSet;

import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.role.RosterPlanner;
import net.methanium.veiled.game.role.RosterAnalysisService;
import net.methanium.veiled.network.view.BookReferenceView;
import net.methanium.veiled.network.view.RosterConfigurationView;
import net.methanium.veiled.network.view.PublicRoleRuleView;

public final class BookReferenceProjector {
    private BookReferenceProjector() {}

    public static BookReferenceView project(long revision, ContentCatalog content, RosterConfiguration configuration) {
        return project(revision, content, configuration, List.of());
    }

    public static BookReferenceView project(long revision, ContentCatalog content, RosterConfiguration configuration,
            Collection<String> setupGuaranteedRoleIds) {
        return project(revision, content, configuration, setupGuaranteedRoleIds, List.of());
    }

    public static BookReferenceView project(long revision, ContentCatalog content, RosterConfiguration configuration,
            Collection<String> setupGuaranteedRoleIds, Collection<PublicRoleRuleView> publicRoleRules) {
        return project(revision, content, configuration, setupGuaranteedRoleIds, publicRoleRules,
            new RosterAnalysisService(new RosterPlanner(content)));
    }

    public static BookReferenceView project(long revision, ContentCatalog content, RosterConfiguration configuration,
            Collection<String> setupGuaranteedRoleIds, Collection<PublicRoleRuleView> publicRoleRules,
            RosterAnalysisService analysis) {
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.ROSTER_VIEW_PROJECT)) {
            var counts = configuration.publicCounts();
            var guaranteed = new TreeSet<>(analysis.analyze(configuration, counts.total()).guaranteedRoles());
            for (String id : setupGuaranteedRoleIds) {
                if (!configuration.possibleRoleIds().contains(id))
                    throw new IllegalArgumentException("Setup-guaranteed role is not possible: " + id);
                content.role(id);
                guaranteed.add(id);
            }
            return new BookReferenceView(revision,
                new RosterConfigurationView(counts.villagers(), counts.burdeners(), counts.accomplices(), counts.instigators(), counts.neutrals()),
                configuration.possibleRoleIds().stream().sorted().toList(),
                List.copyOf(guaranteed),
                publicRoleRules.stream().sorted(Comparator.comparing(PublicRoleRuleView::ownerRoleId)
                    .thenComparing(PublicRoleRuleView::ruleId)).toList(),
                content.allRoles().stream().filter(role -> !role.id().equals("goon_burdener"))
                    .sorted(Comparator.comparing(RoleDefinition::archetype)
                    .thenComparing(RoleDefinition::id)).map(RoleViewProjector::project).toList());
        }
    }
}
