package net.methanium.veiled.network;

import net.methanium.veiled.game.content.*;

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


import static org.junit.jupiter.api.Assertions.*;

import java.util.Set;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.network.view.setup.roster.RosterConfigurationView;

class BookReferenceProjectorTest {
    @Test
    void disablingRolesOnlyChangesPublicAvailability() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        var content = ContentCatalog.fromRegistries();
        var counts = new RosterCounts(5, 0, 1, 1);
        var full = BookReferenceProjector.project(2, content, new RosterConfiguration(counts, content.roles().keySet()));
        var limited = BookReferenceProjector.project(3, content, new RosterConfiguration(counts, Set.of("chef", "baron", "imp")));
        assertEquals(content.allRoles().stream().map(role -> net.methanium.veiled.game.content.role.definition.RoleFamilies.publicRoleId(role.id()))
            .distinct().count(), full.roles().size());
        assertEquals(full.roles(), limited.roles());
        assertEquals(java.util.List.of("baron", "chef", "imp"), limited.availableRoleIds());
        assertEquals(new RosterConfigurationView(5, 0, 1, 1), limited.baseRoster());
        assertEquals(3, limited.revision());
    }

    @Test
    void setupForcedRolesAreReportedAsGuaranteed() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        var content = ContentCatalog.fromRegistries();
        var configuration = new RosterConfiguration(new RosterCounts(5, 0, 1, 1), content.roles().keySet());
        var view = BookReferenceProjector.project(0, content, configuration, java.util.List.of("monk"));
        assertTrue(view.guaranteedRoleIds().contains("monk"));
    }

    @Test
    void suppliedPublicRoleRulesArePreserved() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        var content = ContentCatalog.fromRegistries();
        var rule = new net.methanium.veiled.network.view.reference.PublicRoleRuleView("martyr", "martyr_day",
            java.util.List.of(net.methanium.veiled.network.view.reference.PublicRuleArgumentView.number("day", 3)));
        var view = BookReferenceProjector.project(1, content,
            new RosterConfiguration(new RosterCounts(5, 0, 1, 1), Set.of("chef", "imp", "martyr")),
            java.util.List.of(), java.util.List.of(rule));
        assertEquals(java.util.List.of(rule), view.publicRoleRules());
    }
}
