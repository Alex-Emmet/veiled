package net.methanium.veiled.network.projection.reference;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.util.Comparator;
import java.util.List;
import java.util.Collection;
import java.util.TreeSet;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;
import net.methanium.veiled.game.content.role.roster.search.RosterAnalysisService;
import net.methanium.veiled.network.view.reference.BookReferenceView;
import net.methanium.veiled.network.view.setup.roster.RosterConfigurationView;
import net.methanium.veiled.network.view.reference.PublicRoleRuleView;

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
