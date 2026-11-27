package net.methanium.veiled.game.knowledge.information.publicmodel;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.definition.PublicRoleExpansion.PrerequisiteScope;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.content.role.setup.RoleSetupConstraints;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import org.junit.jupiter.api.Test;

class PublicRoleExpansionTest {
    @Test
    void configuredScopeRequiresConfiguredOwnerAndPrerequisites() {
        var owner = role("owner", RoleArchetype.VILLAGER,
            expansion(PrerequisiteScope.CONFIGURED, "result", Set.of(), Set.of()));
        var content = catalog(seed(), owner,
            role("condition", RoleArchetype.VILLAGER,
                expansion(PrerequisiteScope.CONFIGURED, "result", Set.of("instigator"), Set.of()),
                expansion(PrerequisiteScope.CONFIGURED, "result", Set.of(), Set.of(RoleArchetype.INSTIGATOR))),
            role("instigator", RoleArchetype.INSTIGATOR), role("result", RoleArchetype.BURDENER));

        assertEquals(List.of("condition", "instigator", "owner", "seed"), ids(content, "seed", "condition"));
        assertTrue(ids(content, "seed", "owner").contains("result"));
        assertTrue(ids(content, "condition", "instigator").contains("result"));
    }

    @Test
    void reachableScopeAllowsTransitiveOwnerIdsAndArchetypes() {
        var owner = role("owner", RoleArchetype.VILLAGER,
            expansion(PrerequisiteScope.REACHABLE, "result", Set.of("instigator"), Set.of(RoleArchetype.INSTIGATOR)));
        var content = catalog(seed(), owner,
            role("instigator", RoleArchetype.INSTIGATOR), role("result", RoleArchetype.BURDENER));

        assertEquals(List.of("instigator", "owner", "result", "seed"), ids(content, "seed"));
    }

    @Test
    void rejectsUnknownIdsEvenOnDisabledDeclarations() {
        for (var expansion : List.of(
                expansion(PrerequisiteScope.CONFIGURED, "unknown", Set.of(), Set.of()),
                expansion(PrerequisiteScope.CONFIGURED, "owner", Set.of("unknown"), Set.of()))) {
            assertThrows(IllegalArgumentException.class, () -> catalog(role("owner", RoleArchetype.VILLAGER, expansion)));
        }
        assertThrows(IllegalArgumentException.class, () -> ids(catalog(role("owner", RoleArchetype.VILLAGER)), "unknown"));
    }

    @Test
    void cyclesTerminate() {
        var first = role("z", RoleArchetype.VILLAGER,
            expansion(PrerequisiteScope.REACHABLE, "a", Set.of(), Set.of()));
        var second = role("a", RoleArchetype.VILLAGER,
            expansion(PrerequisiteScope.REACHABLE, "z", Set.of(), Set.of()));

        assertEquals(List.of("a", "z"), ids(catalog(first, second), "z"));
        assertEquals(List.of(), ids(catalog(first, second)));
    }

    @Test
    void resultsAreSortedRegardlessOfCatalogueOrder() {
        var first = role("z", RoleArchetype.VILLAGER);
        var second = role("a", RoleArchetype.VILLAGER);

        assertEquals(List.of("a", "z"), ids(catalog(first, second), "z", "a"));
        assertEquals(ids(catalog(first, second), "z", "a"), ids(catalog(second, first), "a", "z"));
    }

    @Test
    void builderAndConstraintReplacementPreserveExpansionAndSetupDefaults() {
        var expansion = expansion(PrerequisiteScope.REACHABLE, "owner", Set.of(), Set.of());
        var original = role("owner", RoleArchetype.VILLAGER, expansion);
        var constraint = RoleSetupConstraints.otherRole("another role", role -> true);
        var updated = original.withSetupConstraints(constraint);

        assertEquals(List.of(expansion), updated.setup().publicExpansions());
        assertEquals(List.of(constraint), updated.setup().constraints());
        assertEquals(List.of(constraint), updated.withPublicExpansions(expansion).setup().constraints());
        assertNull(updated.setup().rosterModifier());
        assertSame(RoleSetupHooks.NONE, updated.setup().hook());
        assertEquals(List.of(), new RoleSetupSpec(null, null, List.of()).publicExpansions());
    }

    private static PublicRoleExpansion expansion(PrerequisiteScope scope, String produced,
            Set<String> required, Set<RoleArchetype> archetypes) {
        return new PublicRoleExpansion(scope, Set.of(produced), required, archetypes);
    }

    private static RoleDefinition seed() {
        return role("seed", RoleArchetype.VILLAGER,
            new PublicRoleExpansion(PrerequisiteScope.CONFIGURED, Set.of("owner", "instigator"), Set.of(), Set.of()));
    }

    private static RoleDefinition role(String id, RoleArchetype archetype, PublicRoleExpansion... expansions) {
        return RoleDefinition.builder(id)
            .identity(new RoleIdentitySpec(RoleTextKeys.veiled(id, ""), Team.GOOD, archetype, RoleScores.UNSCORED))
            .setup(new RoleSetupSpec(null, null, List.of(), List.of(expansions)))
            .build();
    }

    private static ContentCatalog catalog(RoleDefinition... roles) {
        return new ContentCatalog(List.of(roles).stream().collect(Collectors.toMap(RoleDefinition::id, role -> role)),
            Map.of(), Map.of());
    }

    private static List<String> ids(ContentCatalog content, String... configured) {
        return CandidateRoles.ids(content, new RosterConfiguration(new RosterCounts(0, 0, 0, 0), Set.of(configured)));
    }
}
