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
    List<VoteModifier> voteModifiers,
    List<DeathInterceptor> deathInterceptors,
    List<RegistrationModifier> registrationModifiers,
    List<LethalImmunityRule> lethalImmunities,
    RoleSetupHook setupHook,
    List<RoleWinRule> winRules,
    List<WinSuppressionRule> winSuppressions
) {
    public RoleDefinition {
        abilityIds = List.copyOf(abilityIds);
        voteModifiers = List.copyOf(voteModifiers);
        deathInterceptors = List.copyOf(deathInterceptors);
        registrationModifiers = List.copyOf(registrationModifiers);
        lethalImmunities = List.copyOf(lethalImmunities);
        winRules = List.copyOf(winRules);
        winSuppressions = List.copyOf(winSuppressions);
        if (setupHook == null) setupHook = RoleSetupHooks.NONE;
    }

    public RoleDefinition(
        String id,
        String nameTranslationKey,
        String descriptionTranslationKey,
        Team team,
        RoleArchetype archetype,
        List<String> abilityIds,
        RosterModifier rosterModifier
    ) {
        this(id, nameTranslationKey, descriptionTranslationKey, team, archetype,
            abilityIds, rosterModifier, List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE,
            List.of(), List.of());
    }

    public RoleDefinition(String id, String nameTranslationKey, String descriptionTranslationKey,
            Team team, RoleArchetype archetype, List<String> abilityIds,
            RosterModifier rosterModifier, List<VoteModifier> voteModifiers) {
        this(id, nameTranslationKey, descriptionTranslationKey, team, archetype, abilityIds,
            rosterModifier, voteModifiers, List.of(), List.of(), List.of(), RoleSetupHooks.NONE,
            List.of(), List.of());
    }

    public RoleDefinition(String id, String nameTranslationKey, String descriptionTranslationKey,
            Team team, RoleArchetype archetype, List<String> abilityIds, RosterModifier rosterModifier,
            List<VoteModifier> voteModifiers, List<DeathInterceptor> deathInterceptors,
            List<RegistrationModifier> registrationModifiers) {
        this(id, nameTranslationKey, descriptionTranslationKey, team, archetype, abilityIds, rosterModifier,
            voteModifiers, deathInterceptors, registrationModifiers, List.of(), RoleSetupHooks.NONE,
            List.of(), List.of());
    }
}
