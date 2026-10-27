package net.methanium.veiled.game.role.synergy;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.information.registration.PublicRegistrations;

public final class RoleSynergyRules {
    private RoleSynergyRules() {}

    public static List<RoleSynergyRule> basic() {
        var kills = RoleCapabilities.INSTIGATOR_NIGHT_KILL;
        return List.of(
            new RoleSynergyRule("sage", "no_instigator_night_kill", RoleSynergyKind.UNUSABLE, kills),
            new RoleSynergyRule("monk", "no_instigator_night_kill", RoleSynergyKind.UNUSABLE, kills),
            new RoleSynergyRule("soldier", "no_instigator_night_kill", RoleSynergyKind.UNUSABLE, kills),
            new RoleSynergyRule("bodyguard", "no_instigator_night_kill", RoleSynergyKind.UNUSABLE, kills),
            new RoleSynergyRule("grandmother", "no_instigator_night_kill", RoleSynergyKind.PARTIALLY_IMPAIRED, kills),
            new RoleSynergyRule("mayor", "no_instigator_night_kill", RoleSynergyKind.PARTIALLY_IMPAIRED, kills));
    }

    public static List<PlayerCountSynergyRule> playerCountRules() {
        return List.of(
            new PlayerCountSynergyRule("scarlet_woman", "minimum_players", 5),
            new PlayerCountSynergyRule("zealot", "minimum_players", 5),
            new PlayerCountSynergyRule("witch", "minimum_players", 4),
            new PlayerCountSynergyRule("innkeeper", "minimum_players", 3),
            new PlayerCountSynergyRule("taster", "minimum_players", 2),
            new PlayerCountSynergyRule("bodyguard", "minimum_players", 2));
    }

    public static List<RoleSynergyRule> forContext(RoleSynergyContext context) {
        var kills = matching(context, role -> RoleCapabilities.has(role, context.content(), RoleCapability.INSTIGATOR_NIGHT_KILL));
        var rules = new ArrayList<>(basic().stream().map(rule -> new RoleSynergyRule(rule.affectedRoleId(),
            rule.mechanicId(), rule.kind(), kills)).toList());
        rules.add(new RoleSynergyRule("sentinel", "no_ability_attack", RoleSynergyKind.UNUSABLE,
            matching(context, role -> RoleCapabilities.has(role, context.content(), RoleCapability.CAUSES_ABILITY_ATTACK_DEATH))));
        rules.add(new RoleSynergyRule("auditor", "no_counted_vote_modifier", RoleSynergyKind.PARTIALLY_IMPAIRED,
            matching(context, role -> RoleCapabilities.has(role, context.content(),
                RoleCapability.CAN_DIFFER_SHOWN_COUNTED_VOTE))));
        rules.add(new RoleSynergyRule("apothecary", "no_poison_or_devour", RoleSynergyKind.PARTIALLY_IMPAIRED,
            matching(context, role -> RoleCapabilities.has(role, context.content(), RoleCapability.APPLIES_POISONED)
                || RoleCapabilities.has(role, context.content(), RoleCapability.APPLIES_DEVOURED))));
        if (context.roleRules() != null) rules.add(new RoleSynergyRule("exorcist",
            "no_suppressible_instigator_action", RoleSynergyKind.UNUSABLE,
            matching(context, role -> RoleCapabilities.hasSuppressibleNightAction(
                role, context.content(), context.roleRules()))));
        rules.add(new RoleSynergyRule("mourner", "no_accomplice_execution", RoleSynergyKind.UNUSABLE,
            matching(context, role -> role.archetype() == RoleArchetype.ACCOMPLICE)));
        var good = matching(context, role -> role.team() == Team.GOOD);
        for (String role : List.of("farmer", "moonchild")) rules.add(new RoleSynergyRule(role,
            "no_other_good", RoleSynergyKind.UNUSABLE, good));
        var pool = context.publicRolePool();
        var villagers = matching(context, role -> PublicRegistrations.possibleRegistrations(role, pool).stream()
            .anyMatch(identity -> identity.archetype() == RoleArchetype.VILLAGER));
        for (String role : List.of("professor", "virgin")) rules.add(new RoleSynergyRule(role,
            "no_villager_registration", RoleSynergyKind.UNUSABLE, villagers));
        // Absence of any possible matching registration makes the truthful reading deterministic.
        for (String role : List.of("clockmaker", "investigator", "librarian", "washerwoman")) {
            RoleArchetype archetype = switch (role) {
                case "librarian" -> RoleArchetype.BURDENER;
                case "washerwoman" -> RoleArchetype.VILLAGER;
                default -> RoleArchetype.ACCOMPLICE;
            };
            rules.add(new RoleSynergyRule(role, "no_" + archetype.name().toLowerCase(java.util.Locale.ROOT)
                + "_information_subject", RoleSynergyKind.PREDICTABLE_INFORMATION,
                matching(context, subject -> PublicRegistrations.possibleRegistrations(subject, pool).stream()
                    .anyMatch(identity -> identity.archetype() == archetype))));
        }
        return List.copyOf(rules);
    }

    private static Set<String> matching(RoleSynergyContext context, Predicate<RoleDefinition> predicate) {
        return context.publicRolePool().stream().filter(predicate).map(RoleDefinition::id)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
}
