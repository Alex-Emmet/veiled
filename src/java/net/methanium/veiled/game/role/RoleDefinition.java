package net.methanium.veiled.game.role;

import java.util.List;
import net.methanium.veiled.game.death.DeathInterceptor;
import net.methanium.veiled.game.information.registration.RegistrationModifier;
import net.methanium.veiled.game.meeting.VoteModifier;
import net.methanium.veiled.game.death.LethalImmunityRule;
import net.methanium.veiled.game.win.RoleWinRule;
import net.methanium.veiled.game.win.WinSuppressionRule;

public record RoleDefinition(
    String id,
    String nameTranslationKey,
    String descriptionTranslationKey,

    Team team,
    RoleArchetype archetype,

    List<String> abilityIds,

    RosterModifier rosterModifier,
    List<RoleModifierBinding<VoteModifier>> voteModifiers,
    List<RoleModifierBinding<DeathInterceptor>> deathInterceptors,
    List<RoleModifierBinding<RegistrationModifier>> registrationModifiers,
    List<RoleModifierBinding<LethalImmunityRule>> lethalImmunities,
    RoleScores scores,
    RoleCatalog catalog,
    RoleSetupHook setupHook,
    List<RoleWinRule> winRules,
    List<WinSuppressionRule> winSuppressions
) {
    public RoleDefinition(
        String id, String nameTranslationKey, String descriptionTranslationKey,
        Team team, RoleArchetype archetype, List<String> abilityIds,
        RosterModifier rosterModifier,
        List<RoleModifierBinding<VoteModifier>> voteModifiers,
        List<RoleModifierBinding<DeathInterceptor>> deathInterceptors,
        List<RoleModifierBinding<RegistrationModifier>> registrationModifiers,
        List<RoleModifierBinding<LethalImmunityRule>> lethalImmunities,
        RoleSetupHook setupHook, List<RoleWinRule> winRules,
        List<WinSuppressionRule> winSuppressions
    ) {
        this(id, nameTranslationKey, descriptionTranslationKey, team, archetype, abilityIds, rosterModifier,
            voteModifiers, deathInterceptors, registrationModifiers, lethalImmunities, RoleScores.UNSCORED,
            RoleCatalog.DEVELOPMENT, setupHook, winRules, winSuppressions);
    }

    public RoleDefinition(
        String id, String nameTranslationKey, String descriptionTranslationKey,
        Team team, RoleArchetype archetype, List<String> abilityIds,
        RosterModifier rosterModifier, List<net.methanium.veiled.game.meeting.VoteModifier> voteModifiers
    ) {
        this(id, nameTranslationKey, descriptionTranslationKey, team, archetype, abilityIds, rosterModifier,
            voteModifiers.stream().map(RoleModifierBinding::aliveOnly).toList(), List.of(), List.of(), List.of(),
            RoleScores.UNSCORED, RoleCatalog.DEVELOPMENT, RoleSetupHooks.NONE, List.of(), List.of());
    }

    public RoleDefinition {
        abilityIds = List.copyOf(abilityIds);
        voteModifiers = List.copyOf(voteModifiers);
        deathInterceptors = List.copyOf(deathInterceptors);
        registrationModifiers = List.copyOf(registrationModifiers);
        lethalImmunities = List.copyOf(lethalImmunities);
        winRules = List.copyOf(winRules);
        winSuppressions = List.copyOf(winSuppressions);
        if (setupHook == null) setupHook = RoleSetupHooks.NONE;
        if (scores == null) scores = RoleScores.UNSCORED;
        if (catalog == null) catalog = RoleCatalog.DEVELOPMENT;
    }
}
