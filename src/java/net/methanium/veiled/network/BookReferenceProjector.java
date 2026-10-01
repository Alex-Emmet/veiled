package net.methanium.veiled.network;

import java.util.Comparator;

import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.network.view.BookReferenceView;
import net.methanium.veiled.network.view.RosterConfigurationView;

public final class BookReferenceProjector {
    private BookReferenceProjector() {}

    public static BookReferenceView project(long revision, ContentCatalog content, RosterConfiguration configuration) {
        var counts = configuration.publicCounts();
        return new BookReferenceView(revision,
            new RosterConfigurationView(counts.villagers(), counts.burdeners(), counts.accomplices(), counts.instigators()),
            configuration.possibleRoleIds().stream().sorted().toList(),
            content.allRoles().stream().sorted(Comparator.comparing(RoleDefinition::archetype)
                .thenComparing(RoleDefinition::id)).map(RoleViewProjector::project).toList());
    }
}
