package net.methanium.veiled.network.projection.setup;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.methanium.veiled.config.model.WaitingRosterConfig;
import net.methanium.veiled.config.presets.RosterPreset;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleFamilies;
import net.methanium.veiled.game.content.role.roster.search.RosterConfigurationValidator;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyIssue;
import net.methanium.veiled.network.projection.gameplay.RoleViewProjector;
import net.methanium.veiled.network.view.setup.roster.*;

public final class SetupRosterProjector {
    private SetupRosterProjector() {}

    public static RosterSetupView project(long revision, ContentCatalog content, WaitingRosterConfig roster,
            int playerCount, RosterConfigurationValidator.Result validation, List<RoleSynergyIssue> synergy) {
        var configuration = roster.configuration();
        var selectedRoles = configuration.possibleRoleIds();
        List<RoleSetupIssueView> issues = validation.issues().stream()
            .map(RosterIssueProjector::project)
            .collect(Collectors.toCollection(ArrayList::new));
        synergy.forEach(warning -> issues.add(
            new RoleSetupIssueView(
                RoleSetupIssueSeverity.WARNING, warning.code(), warning.arguments())));
        issues.sort(Comparator.comparing((RoleSetupIssueView issue) ->
            issue.severity() != RoleSetupIssueSeverity.ERROR)
            .thenComparing(RoleSetupIssueView::code));
        List<RoleSetupArchetypeView> summaries = new ArrayList<>();
        for (var archetype : RoleArchetype.values()) {
            int candidates = (int) selectedRoles.stream().map(content.roles()::get)
                .filter(role -> role != null && role.archetype() == archetype)
                .map(role -> RoleFamilies.publicRoleId(role.id())).distinct().count();
            summaries.add(new RoleSetupArchetypeView(
                archetype.name(), configuration.publicCounts().get(archetype), candidates));
        }
        List<RoleSetupEntryView> roles = content.allRoles().stream()
            .filter(role -> !role.id().equals("goon_burdener"))
            .sorted(Comparator.comparing(RoleDefinition::archetype)
                .thenComparing(RoleDefinition::id))
            .map(role -> {
                var variants = role.id().equals("goon") ? RoleFamilies.GOON : Set.of(role.id());
                return new RoleSetupEntryView(
                    RoleViewProjector.project(role),
                    variants.stream().anyMatch(selectedRoles::contains),
                    variants.stream().allMatch(validation.impossibleRoles()::contains),
                    variants.stream().anyMatch(validation.guaranteedRoles()::contains));
            })
            .toList();
        List<RosterPresetOptionView> presets = content.presets().values().stream()
            .sorted(Comparator.comparing(RosterPreset::id))
            .map(preset -> new RosterPresetOptionView(
                preset.id(), preset.supports(playerCount), preset.countsByPlayerCount().keySet().stream().sorted().toList())).toList();
        return new RosterSetupView(revision, roster.sourcePresetId(), playerCount, presets, summaries, roles, issues);
    }
}
