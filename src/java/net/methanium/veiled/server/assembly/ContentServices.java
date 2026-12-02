package net.methanium.veiled.server.assembly;

import net.methanium.veiled.config.model.WaitingRosterConfigurationEditor;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.role.roster.search.RosterAllocator;
import net.methanium.veiled.game.content.role.roster.search.RosterAnalysisService;
import net.methanium.veiled.game.content.role.roster.search.RosterConfigurationValidator;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyQueries;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyValidator;

/** Constructs the content and roster services that do not depend on the manager. */
public record ContentServices(ContentCatalog content, WaitingRosterConfigurationEditor editor,
        RosterPlanner planner, RosterAllocator allocator, RosterAnalysisService analysis,
        RosterConfigurationValidator validator, RoleSynergyValidator synergy) {
    static ContentServices create(AssemblyRollback rollback) {
        var content = ContentCatalog.fromRegistries();
        var editor = new WaitingRosterConfigurationEditor(content);
        var planner = new RosterPlanner(content);
        var allocator = new RosterAllocator(content, planner);
        rollback.own("roster allocator", () -> { allocator.close(); return true; });
        var analysis = new RosterAnalysisService(planner);
        return new ContentServices(content, editor, planner, allocator, analysis,
            new RosterConfigurationValidator(content, analysis),
            new RoleSynergyValidator(planner, new RoleSynergyQueries(content, planner)));
    }
}
