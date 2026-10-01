package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.network.BookReferenceProjector;

class RoleBookRoleListTest {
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
        assertEquals(content.roles().keySet(), seen);
    }
}
