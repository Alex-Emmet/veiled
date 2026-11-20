package net.methanium.veiled.game.content.role.synergy;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.knowledge.information.registration.PublicRegistrations;

public final class RoleSynergyRules {
    private RoleSynergyRules() {}

    public static List<RoleSynergyRule> basic() {
        var kills = RoleCapabilities.INSTIGATOR_NIGHT_KILL;
        return List.of(
            new RoleSynergyRule("vigilant", "no_instigator_night_kill", RoleSynergyKind.UNUSABLE, kills),
            new RoleSynergyRule("sage", "no_instigator_night_kill", RoleSynergyKind.UNUSABLE, kills),
            new RoleSynergyRule("trap_maker", "no_instigator_night_kill", RoleSynergyKind.UNUSABLE, kills),
            new RoleSynergyRule("monk", "no_instigator_night_kill", RoleSynergyKind.UNUSABLE, kills),
            new RoleSynergyRule("soldier", "no_instigator_night_kill", RoleSynergyKind.UNUSABLE, kills),
            new RoleSynergyRule("bodyguard", "no_instigator_night_kill", RoleSynergyKind.UNUSABLE, kills),
            new RoleSynergyRule("grandmother", "no_instigator_night_kill", RoleSynergyKind.PARTIALLY_IMPAIRED, kills),
            new RoleSynergyRule("mayor", "no_instigator_night_kill", RoleSynergyKind.PARTIALLY_IMPAIRED, kills));
    }

    public static List<PlayerCountSynergyRule> playerCountRules() {
        return List.of(
            new PlayerCountSynergyRule("suicide_bomber", "minimum_players", 6),
            new PlayerCountSynergyRule("scarlet_woman", "minimum_players", 6),
            new PlayerCountSynergyRule("zealot", "minimum_players", 5),
            new PlayerCountSynergyRule("witch", "minimum_players", 4),
            new PlayerCountSynergyRule("innkeeper", "minimum_players", 3),
            new PlayerCountSynergyRule("taster", "minimum_players", 2),
            new PlayerCountSynergyRule("bodyguard", "minimum_players", 2),
            new PlayerCountSynergyRule("fortune_teller", "minimum_players", 3),
            new PlayerCountSynergyRule("seamstress", "minimum_players", 3),
            new PlayerCountSynergyRule("chambermaid", "minimum_players", 3),
            new PlayerCountSynergyRule("cartographer", "minimum_players", 3));
    }

    public static List<RoleSynergyRule> forContext(RoleSynergyContext context) {
        var kills = matching(context, role -> RoleCapabilities.has(role, context.content(), RoleCapability.INSTIGATOR_NIGHT_KILL));
        var rules = new ArrayList<>(basic().stream().map(rule -> new RoleSynergyRule(rule.affectedRoleId(),
            rule.mechanicId(), rule.kind(), kills)).toList());
        rules.add(new RoleSynergyRule("sentinel", "no_ability_attack", RoleSynergyKind.UNUSABLE,
            matching(context, role -> RoleCapabilities.has(role, context.content(), RoleCapability.CAUSES_ATTRIBUTABLE_NIGHT_DEATH))));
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
        add(rules, "misdirector", "no_redirectable_night_intent", RoleSynergyKind.UNUSABLE, matching(context,
            role -> RoleCapabilities.has(role, context.content(), RoleCapability.HAS_REDIRECTABLE_NIGHT_INTENT)));
        add(rules, "collector", "no_copyable_night_observation", RoleSynergyKind.UNUSABLE, matching(context,
            role -> RoleCapabilities.has(role, context.content(), RoleCapability.PRODUCES_COPYABLE_NIGHT_OBSERVATION)));
        add(rules, "registrar", "no_actual_role_change", RoleSynergyKind.PREDICTABLE_INFORMATION, matching(context,
            role -> RoleCapabilities.has(role, context.content(), RoleCapability.CHANGES_ACTUAL_ROLE)));
        add(rules, "healer", "no_preventable_night_poison", RoleSynergyKind.UNUSABLE, matching(context,
            role -> RoleCapabilities.has(role, context.content(), RoleCapability.APPLIES_PREVENTABLE_NIGHT_POISON)));
        var pool = context.publicRolePool();
        add(rules, "town_crier", "no_accomplice_nominator", RoleSynergyKind.PREDICTABLE_INFORMATION, matching(context,
            role -> PublicRegistrations.possibleRegistrations(role, pool).stream().anyMatch(reg -> reg.archetype() == RoleArchetype.ACCOMPLICE)));
        add(rules, "coroner", "no_good_night_death_source", RoleSynergyKind.UNUSABLE, matching(context,
            role -> RoleCapabilities.has(role, context.content(), RoleCapability.CAUSES_GOOD_NIGHT_DEATH)));
        add(rules, "chambermaid", "no_active_night_selection", RoleSynergyKind.UNUSABLE, matching(context,
            role -> RoleCapabilities.has(role, context.content(), RoleCapability.HAS_ACTIVE_NIGHT_SELECTION)));
        add(rules, "infiltrator", "no_night_target_selection", RoleSynergyKind.UNUSABLE, matching(context,
            role -> RoleCapabilities.has(role, context.content(), RoleCapability.SELECTS_OTHER_PLAYER_AT_NIGHT)));
        add(rules, "fortune_teller", "no_red_herring", RoleSynergyKind.UNUSABLE, matching(context, role -> role.team() == Team.GOOD));
        add(rules, "grandmother", "no_grandmother_link", RoleSynergyKind.UNUSABLE, matching(context,
            role -> PublicRegistrations.possibleRegistrations(role, pool).stream().anyMatch(reg -> reg.team() == Team.GOOD)));
        add(rules, "goon", "no_recruitment_source", RoleSynergyKind.UNUSABLE, matching(context,
            role -> role.abilityIds().stream().map(context.content()::ability).anyMatch(a -> a.trigger() == net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger.ACTIVE_NIGHT
                && a.targetSpec().maximumPlayers() > 0)));
        add(rules, "ravenkeeper", "no_night_death_source", RoleSynergyKind.UNUSABLE, matching(context,
            role -> RoleCapabilities.has(role, context.content(), RoleCapability.CAUSES_ATTRIBUTABLE_NIGHT_DEATH)));
        add(rules, "censor", "no_morning_information", RoleSynergyKind.PARTIALLY_IMPAIRED, matching(context,
            role -> RoleCapabilities.has(role, context.content(), RoleCapability.PRODUCES_MORNING_INFORMATION)));
        add(rules, "snitch", "no_accomplice_execution", RoleSynergyKind.UNUSABLE, matching(context,
            role -> role.archetype() == RoleArchetype.ACCOMPLICE));
        add(rules, "pardoner", "no_good_execution_target", RoleSynergyKind.UNUSABLE, matching(context,
            role -> PublicRegistrations.possibleRegistrations(role, pool).stream().anyMatch(reg -> reg.team() == Team.GOOD)));
        add(rules, "reaper", "no_good_execution_target", RoleSynergyKind.UNUSABLE, matching(context, role -> role.team() == Team.GOOD));
        var good = matching(context, role -> role.team() == Team.GOOD);
        for (String role : List.of("farmer", "moonchild")) rules.add(new RoleSynergyRule(role,
            "no_other_good", RoleSynergyKind.UNUSABLE, good));
        rules.add(new RoleSynergyRule("turncoat", "no_other_evil", RoleSynergyKind.UNUSABLE,
            matching(context, role -> role.team() == Team.BAD)));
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

    private static void add(List<RoleSynergyRule> rules, String affected, String mechanic, RoleSynergyKind kind,
            Set<String> producers) { rules.add(new RoleSynergyRule(affected, mechanic, kind, producers)); }

    private static Set<String> matching(RoleSynergyContext context, Predicate<RoleDefinition> predicate) {
        return context.publicRolePool().stream().filter(predicate).map(RoleDefinition::id)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
}
