package net.methanium.veiled.game.role;

import java.util.List;
import net.methanium.veiled.game.death.DeathInterceptor;
import net.methanium.veiled.game.information.registration.RegistrationModifier;
import net.methanium.veiled.game.meeting.VoteModifier;
import net.methanium.veiled.game.meeting.BoardQualificationRule;
import net.methanium.veiled.game.death.LethalImmunityRule;
import net.methanium.veiled.game.win.RoleWinRule;
import net.methanium.veiled.game.win.WinSuppressionRule;

public record RoleDefinition(
    String id,
    RoleTextKeys text,

    Team team,
    RoleArchetype archetype,

    List<String> abilityIds,

    RosterModifier rosterModifier,
    List<RoleModifierBinding<VoteModifier>> voteModifiers,
    List<RoleModifierBinding<BoardQualificationRule>> boardQualificationRules,
    List<RoleModifierBinding<DeathInterceptor>> deathInterceptors,
    List<RoleModifierBinding<RegistrationModifier>> registrationModifiers,
    List<RoleModifierBinding<LethalImmunityRule>> lethalImmunities,
    RoleScores scores,
    RoleSetupHook setupHook,
    List<RoleWinRule> winRules,
    List<WinSuppressionRule> winSuppressions,
    List<RoleModifierBinding<net.methanium.veiled.game.death.LethalReplacementRule>> lethalReplacements,
    List<RoleSetupConstraint> setupConstraints,
    List<RoleModifierBinding<net.methanium.veiled.game.meeting.NominationModifier>> nominationModifiers
) {
    public RoleDefinition(String id, RoleTextKeys text, Team team, RoleArchetype archetype,
            List<String> abilityIds, RosterModifier rosterModifier, List<RoleModifierBinding<VoteModifier>> votes,
            List<RoleModifierBinding<BoardQualificationRule>> boardRules,
            List<RoleModifierBinding<DeathInterceptor>> deaths, List<RoleModifierBinding<RegistrationModifier>> registrations,
            List<RoleModifierBinding<LethalImmunityRule>> immunities, RoleScores scores, RoleSetupHook setup,
            List<RoleWinRule> winRules, List<WinSuppressionRule> winSuppressions,
            List<RoleModifierBinding<net.methanium.veiled.game.death.LethalReplacementRule>> replacements,
            List<RoleSetupConstraint> constraints) {
        this(id, text, team, archetype, abilityIds, rosterModifier, votes, boardRules, deaths, registrations,
            immunities, scores, setup, winRules, winSuppressions, replacements, constraints, List.of());
    }

    public RoleDefinition withNominationModifiers(List<RoleModifierBinding<net.methanium.veiled.game.meeting.NominationModifier>> modifiers) {
        return new RoleDefinition(id, text, team, archetype, abilityIds, rosterModifier, voteModifiers,
            boardQualificationRules, deathInterceptors, registrationModifiers, lethalImmunities, scores,
            setupHook, winRules, winSuppressions, lethalReplacements, setupConstraints, modifiers);
    }

    public RoleDefinition(String id, RoleTextKeys text, Team team, RoleArchetype archetype,
            List<String> abilityIds, RosterModifier rosterModifier, List<RoleModifierBinding<VoteModifier>> votes,
            List<RoleModifierBinding<BoardQualificationRule>> boardRules,
            List<RoleModifierBinding<DeathInterceptor>> deaths, List<RoleModifierBinding<RegistrationModifier>> registrations,
            List<RoleModifierBinding<LethalImmunityRule>> immunities, RoleScores scores, RoleSetupHook setup,
            List<RoleWinRule> winRules, List<WinSuppressionRule> winSuppressions,
            List<RoleModifierBinding<net.methanium.veiled.game.death.LethalReplacementRule>> replacements) {
        this(id, text, team, archetype, abilityIds, rosterModifier, votes, boardRules, deaths, registrations,
            immunities, scores, setup, winRules, winSuppressions, replacements, List.of());
    }

    public RoleDefinition(String id, RoleTextKeys text, Team team, RoleArchetype archetype,
            List<String> abilityIds, RosterModifier rosterModifier, List<RoleModifierBinding<VoteModifier>> votes,
            List<RoleModifierBinding<BoardQualificationRule>> boardRules,
            List<RoleModifierBinding<DeathInterceptor>> deaths, List<RoleModifierBinding<RegistrationModifier>> registrations,
            List<RoleModifierBinding<LethalImmunityRule>> immunities, RoleScores scores, RoleSetupHook setup,
            List<RoleWinRule> winRules, List<WinSuppressionRule> winSuppressions) {
        this(id, text, team, archetype, abilityIds, rosterModifier, votes, boardRules, deaths, registrations,
            immunities, scores, setup, winRules, winSuppressions, List.of());
    }

    public RoleDefinition withLethalReplacements(
            List<RoleModifierBinding<net.methanium.veiled.game.death.LethalReplacementRule>> rules) {
        return new RoleDefinition(id, text, team, archetype, abilityIds, rosterModifier, voteModifiers,
            boardQualificationRules, deathInterceptors, registrationModifiers, lethalImmunities, scores,
            setupHook, winRules, winSuppressions, rules, setupConstraints, nominationModifiers);
    }

    public RoleDefinition withSetupConstraints(RoleSetupConstraint... constraints) {
        return new RoleDefinition(id, text, team, archetype, abilityIds, rosterModifier, voteModifiers,
            boardQualificationRules, deathInterceptors, registrationModifiers, lethalImmunities, scores,
            setupHook, winRules, winSuppressions, lethalReplacements, List.of(constraints), nominationModifiers);
    }
    public String nameTranslationKey() { return text.name(); }
    public RoleArchetype rosterArchetype() { return id.equals("mummer") ? RoleArchetype.VILLAGER : archetype; }
    public String timingTranslationKey() { return text.timing(); }
    public String abilityTranslationKey() { return text.ability(); }
    public String afterDeathTranslationKey() { return text.afterDeath(); }

    private static RoleTextKeys legacyText(String name, String description) {
        return new RoleTextKeys(name, "", description, "");
    }

    public RoleDefinition(String id, String name, String description, Team team, RoleArchetype archetype,
            List<String> abilityIds, RosterModifier rosterModifier, List<RoleModifierBinding<VoteModifier>> votes,
            List<RoleModifierBinding<DeathInterceptor>> deaths, List<RoleModifierBinding<RegistrationModifier>> registrations,
            List<RoleModifierBinding<LethalImmunityRule>> immunities) {
        this(id, legacyText(name, description), team, archetype, abilityIds, rosterModifier, votes, List.of(), deaths,
            registrations, immunities, RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of());
    }

    public RoleDefinition(String id, String name, String description, Team team, RoleArchetype archetype,
            List<String> abilityIds, RosterModifier rosterModifier, List<RoleModifierBinding<VoteModifier>> votes,
            List<RoleModifierBinding<BoardQualificationRule>> boardRules,
            List<RoleModifierBinding<DeathInterceptor>> deaths, List<RoleModifierBinding<RegistrationModifier>> registrations,
            List<RoleModifierBinding<LethalImmunityRule>> immunities, RoleScores scores, RoleSetupHook setup,
            List<RoleWinRule> winRules, List<WinSuppressionRule> winSuppressions) {
        this(id, legacyText(name, description), team, archetype, abilityIds, rosterModifier, votes, boardRules, deaths,
            registrations, immunities, scores, setup, winRules, winSuppressions);
    }

    public RoleDefinition(String id, String name, String description, Team team, RoleArchetype archetype,
            List<String> abilityIds, RosterModifier rosterModifier, List<RoleModifierBinding<VoteModifier>> votes,
            List<RoleModifierBinding<DeathInterceptor>> deaths, List<RoleModifierBinding<RegistrationModifier>> registrations,
            List<RoleModifierBinding<LethalImmunityRule>> immunities, RoleScores scores, RoleSetupHook setup,
            List<RoleWinRule> winRules, List<WinSuppressionRule> winSuppressions) {
        this(id, legacyText(name, description), team, archetype, abilityIds, rosterModifier, votes, List.of(), deaths,
            registrations, immunities, scores, setup, winRules, winSuppressions);
    }

    public RoleDefinition(String id, String name, String description, Team team, RoleArchetype archetype,
            List<String> abilityIds, RosterModifier rosterModifier, List<RoleModifierBinding<VoteModifier>> votes,
            List<RoleModifierBinding<DeathInterceptor>> deaths, List<RoleModifierBinding<RegistrationModifier>> registrations,
            List<RoleModifierBinding<LethalImmunityRule>> immunities, RoleSetupHook setup,
            List<RoleWinRule> winRules, List<WinSuppressionRule> winSuppressions) {
        this(id, legacyText(name, description), team, archetype, abilityIds, rosterModifier, votes, List.of(), deaths,
            registrations, immunities, RoleScores.UNSCORED, setup, winRules, winSuppressions);
    }

    public RoleDefinition(String id, String name, String description, Team team, RoleArchetype archetype,
            List<String> abilityIds, RosterModifier rosterModifier, List<net.methanium.veiled.game.meeting.VoteModifier> votes) {
        this(id, legacyText(name, description), team, archetype, abilityIds, rosterModifier,
            votes.stream().map(vote -> RoleModifierBinding.aliveOnly("legacy_vote_modifier", vote)).toList(), List.of(), List.of(), List.of(),
            RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of());
    }

    public RoleDefinition(
        String id, RoleTextKeys text,
        Team team, RoleArchetype archetype, List<String> abilityIds,
        RosterModifier rosterModifier,
        List<RoleModifierBinding<VoteModifier>> voteModifiers,
        List<RoleModifierBinding<DeathInterceptor>> deathInterceptors,
        List<RoleModifierBinding<RegistrationModifier>> registrationModifiers,
        List<RoleModifierBinding<LethalImmunityRule>> lethalImmunities,
        RoleSetupHook setupHook, List<RoleWinRule> winRules,
        List<WinSuppressionRule> winSuppressions
    ) {
        this(id, text, team, archetype, abilityIds, rosterModifier,
            voteModifiers, List.of(), deathInterceptors, registrationModifiers, lethalImmunities, RoleScores.UNSCORED,
            setupHook, winRules, winSuppressions);
    }

    public RoleDefinition(String id, RoleTextKeys text, Team team, RoleArchetype archetype,
            List<String> abilityIds, RosterModifier rosterModifier,
            List<RoleModifierBinding<VoteModifier>> voteModifiers,
            List<RoleModifierBinding<DeathInterceptor>> deathInterceptors,
            List<RoleModifierBinding<RegistrationModifier>> registrationModifiers,
            List<RoleModifierBinding<LethalImmunityRule>> lethalImmunities, RoleScores scores,
            RoleSetupHook setupHook, List<RoleWinRule> winRules, List<WinSuppressionRule> winSuppressions) {
        this(id, text, team, archetype, abilityIds, rosterModifier, voteModifiers, List.of(), deathInterceptors,
            registrationModifiers, lethalImmunities, scores, setupHook, winRules, winSuppressions);
    }

    public RoleDefinition(
        String id, RoleTextKeys text,
        Team team, RoleArchetype archetype, List<String> abilityIds,
        RosterModifier rosterModifier, List<net.methanium.veiled.game.meeting.VoteModifier> voteModifiers
    ) {
        this(id, text, team, archetype, abilityIds, rosterModifier,
            voteModifiers.stream().map(vote -> RoleModifierBinding.aliveOnly("legacy_vote_modifier", vote)).toList(), List.of(), List.of(), List.of(), List.of(),
            RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of());
    }

    public RoleDefinition {
        nominationModifiers = List.copyOf(nominationModifiers);
        abilityIds = List.copyOf(abilityIds);
        voteModifiers = List.copyOf(voteModifiers);
        boardQualificationRules = List.copyOf(boardQualificationRules);
        deathInterceptors = List.copyOf(deathInterceptors);
        registrationModifiers = List.copyOf(registrationModifiers);
        lethalImmunities = List.copyOf(lethalImmunities);
        lethalReplacements = List.copyOf(lethalReplacements);
        setupConstraints = List.copyOf(setupConstraints);
        winRules = List.copyOf(winRules);
        winSuppressions = List.copyOf(winSuppressions);
        if (setupHook == null) setupHook = RoleSetupHooks.NONE;
        if (scores == null) scores = RoleScores.UNSCORED;
    }
}
