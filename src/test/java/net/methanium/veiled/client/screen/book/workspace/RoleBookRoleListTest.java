package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.client.screen.*;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.network.projection.reference.BookReferenceProjector;

class RoleBookRoleListTest {
    @Test
    void publicEligibilityNeverClaimsHiddenSelection() {
        var view = new net.methanium.veiled.network.view.reference.BookReferenceView(1, null,
            java.util.List.of("possible", "guaranteed"), java.util.List.of("guaranteed"), java.util.List.of(), java.util.List.of());
        assertEquals(RoleBookEligibility.GUARANTEED, RoleBookEligibility.of(view, "guaranteed"));
        assertEquals(RoleBookEligibility.POSSIBLE, RoleBookEligibility.of(view, "possible"));
        assertEquals(RoleBookEligibility.REFERENCE_ONLY, RoleBookEligibility.of(view, "reference"));
    }
    @Test
    void everyInstalledRoleAppearsInExactlyOneChapterRegardlessOfAvailability() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        var content = ContentCatalog.fromRegistries();
        var reference = BookReferenceProjector.project(0, content,
            new RosterConfiguration(new RosterCounts(1, 0, 0, 0), Set.of("chef")));
        var seen = new HashSet<String>();
        for (var chapter : RoleArchetype.values()) {
            for (var role : RoleBookRoleList.roles(reference, chapter)) {
                assertEquals(chapter.name(), role.archetype());
                assertTrue(seen.add(role.id()), "Role appeared twice: " + role.id());
            }
        }
        assertEquals(content.roles().keySet().stream().map(net.methanium.veiled.game.content.role.definition.RoleFamilies::publicRoleId)
            .collect(java.util.stream.Collectors.toSet()), seen);
    }
}
