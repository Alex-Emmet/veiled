package net.methanium.veiled.game.content.role.definition;

import java.util.Set;
import net.methanium.veiled.game.knowledge.presentation.RuleConcept;

import net.methanium.veiled.game.mechanics.death.rules.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.List;
import net.methanium.veiled.game.mechanics.death.rules.DeathInterceptor;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationModifier;
import net.methanium.veiled.game.mechanics.meeting.VoteModifier;
import net.methanium.veiled.game.mechanics.meeting.board.BoardQualificationRule;
import net.methanium.veiled.game.mechanics.death.rules.LethalImmunityRule;
import net.methanium.veiled.game.mechanics.win.rules.RoleWinRule;
import net.methanium.veiled.game.mechanics.win.rules.WinSuppressionRule;

public record RoleDefinition(String id, RoleIdentitySpec identity, List<String> abilityIds,
        RoleSetupSpec setup, RoleModifierSpec modifiers, RoleVictorySpec victory, Set<RuleConcept> concepts) {
    public RoleDefinition {
        java.util.Objects.requireNonNull(identity);
        java.util.Objects.requireNonNull(setup);
        java.util.Objects.requireNonNull(modifiers);
        java.util.Objects.requireNonNull(victory);
        abilityIds = List.copyOf(abilityIds);
        concepts = Set.copyOf(concepts);
    }

    public RoleDefinition(String id, RoleIdentitySpec identity, List<String> abilities, RoleSetupSpec setup,
            RoleModifierSpec modifiers, RoleVictorySpec victory) {
        this(id, identity, abilities, setup, modifiers, victory, Set.of());
    }

    public RoleDefinition withConcepts(RuleConcept... values) {
        return new RoleDefinition(id, identity, abilityIds, setup, modifiers, victory, Set.of(values));
    }

    public RoleDefinition(String id, RoleTextKeys text, Team team, RoleArchetype archetype,
            List<String> abilityIds, RosterModifier rosterModifier, List<RoleModifierBinding<VoteModifier>> votes,
            List<RoleModifierBinding<BoardQualificationRule>> boardRules,
            List<RoleModifierBinding<DeathInterceptor>> deaths, List<RoleModifierBinding<RegistrationModifier>> registrations,
            List<RoleModifierBinding<LethalImmunityRule>> immunities, RoleScores scores, RoleSetupHook hook,
            List<RoleWinRule> winRules, List<WinSuppressionRule> suppressions,
            List<RoleModifierBinding<net.methanium.veiled.game.mechanics.death.rules.LethalReplacementRule>> replacements,
            List<RoleSetupConstraint> constraints,
            List<RoleModifierBinding<net.methanium.veiled.game.mechanics.meeting.nomination.NominationModifier>> nominations) {
        this(id, new RoleIdentitySpec(text, team, archetype, scores), abilityIds,
            new RoleSetupSpec(rosterModifier, hook, constraints),
            new RoleModifierSpec(votes, nominations, boardRules, deaths, registrations, immunities, replacements),
            new RoleVictorySpec(winRules, suppressions));
    }

    public RoleDefinition(String id, RoleTextKeys text, Team team, RoleArchetype archetype,
            List<String> abilityIds, RosterModifier rosterModifier, List<RoleModifierBinding<VoteModifier>> votes,
            List<RoleModifierBinding<BoardQualificationRule>> boardRules,
            List<RoleModifierBinding<DeathInterceptor>> deaths, List<RoleModifierBinding<RegistrationModifier>> registrations,
            List<RoleModifierBinding<LethalImmunityRule>> immunities, RoleScores scores, RoleSetupHook setup,
            List<RoleWinRule> winRules, List<WinSuppressionRule> winSuppressions,
            List<RoleModifierBinding<net.methanium.veiled.game.mechanics.death.rules.LethalReplacementRule>> replacements,
            List<RoleSetupConstraint> constraints) {
        this(id, text, team, archetype, abilityIds, rosterModifier, votes, boardRules, deaths, registrations,
            immunities, scores, setup, winRules, winSuppressions, replacements, constraints, List.of());
    }

    public RoleDefinition(String id, RoleTextKeys text, Team team, RoleArchetype archetype,
            List<String> abilityIds, RosterModifier rosterModifier, List<RoleModifierBinding<VoteModifier>> votes,
            List<RoleModifierBinding<BoardQualificationRule>> boardRules,
            List<RoleModifierBinding<DeathInterceptor>> deaths, List<RoleModifierBinding<RegistrationModifier>> registrations,
            List<RoleModifierBinding<LethalImmunityRule>> immunities, RoleScores scores, RoleSetupHook setup,
            List<RoleWinRule> winRules, List<WinSuppressionRule> winSuppressions,
            List<RoleModifierBinding<net.methanium.veiled.game.mechanics.death.rules.LethalReplacementRule>> replacements) {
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

    public RoleDefinition withNominationModifiers(List<RoleModifierBinding<net.methanium.veiled.game.mechanics.meeting.nomination.NominationModifier>> nominations) {
        return withModifiers(new RoleModifierSpec(modifiers.votes(), nominations, modifiers.boardQualification(),
            modifiers.deathInterceptors(), modifiers.registrations(), modifiers.immunities(), modifiers.replacements()));
    }
    public RoleDefinition withVoteModifiers(List<RoleModifierBinding<VoteModifier>> votes) {
        return withModifiers(new RoleModifierSpec(votes, modifiers.nominations(), modifiers.boardQualification(),
            modifiers.deathInterceptors(), modifiers.registrations(), modifiers.immunities(), modifiers.replacements()));
    }
    public RoleDefinition withLethalImmunities(List<RoleModifierBinding<LethalImmunityRule>> immunities) {
        return withModifiers(new RoleModifierSpec(modifiers.votes(), modifiers.nominations(), modifiers.boardQualification(),
            modifiers.deathInterceptors(), modifiers.registrations(), immunities, modifiers.replacements()));
    }
    public RoleDefinition withLethalReplacements(List<RoleModifierBinding<net.methanium.veiled.game.mechanics.death.rules.LethalReplacementRule>> replacements) {
        return withModifiers(new RoleModifierSpec(modifiers.votes(), modifiers.nominations(), modifiers.boardQualification(),
            modifiers.deathInterceptors(), modifiers.registrations(), modifiers.immunities(), replacements));
    }
    private RoleDefinition withModifiers(RoleModifierSpec value) {
        return new RoleDefinition(id, identity, abilityIds, setup, value, victory, concepts);
    }
    public RoleDefinition withSetupConstraints(RoleSetupConstraint... constraints) {
        return new RoleDefinition(id, identity, abilityIds,
            new RoleSetupSpec(setup.rosterModifier(), setup.hook(), List.of(constraints), setup.publicExpansions()),
            modifiers, victory, concepts);
    }

    public RoleDefinition withPublicExpansions(PublicRoleExpansion... expansions) {
        return new RoleDefinition(id, identity, abilityIds,
            new RoleSetupSpec(setup.rosterModifier(), setup.hook(), setup.constraints(), List.of(expansions)),
            modifiers, victory, concepts);
    }

    public String nameTranslationKey() { return identity.text().name(); }
    public RoleArchetype rosterArchetype() { return id.equals("mummer") ? RoleArchetype.VILLAGER : identity.archetype(); }
    public String timingTranslationKey() { return identity.text().timing(); }
    public String abilityTranslationKey() { return identity.text().ability(); }
    public String afterDeathTranslationKey() { return identity.text().afterDeath(); }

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
            List<String> abilityIds, RosterModifier rosterModifier, List<net.methanium.veiled.game.mechanics.meeting.VoteModifier> votes) {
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
        RosterModifier rosterModifier, List<net.methanium.veiled.game.mechanics.meeting.VoteModifier> voteModifiers
    ) {
        this(id, text, team, archetype, abilityIds, rosterModifier,
            voteModifiers.stream().map(vote -> RoleModifierBinding.aliveOnly("legacy_vote_modifier", vote)).toList(), List.of(), List.of(), List.of(), List.of(),
            RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of());
    }

    public static RoleDefinitionBuilder builder(String id) { return new RoleDefinitionBuilder(id); }
    public RoleTextKeys text() { return identity.text(); }
    public Team team() { return identity.team(); }
    public RoleArchetype archetype() { return identity.archetype(); }
    public RoleScores scores() { return identity.scores(); }
    public RosterModifier rosterModifier() { return setup.rosterModifier(); }
    public RoleSetupHook setupHook() { return setup.hook(); }
    public List<RoleSetupConstraint> setupConstraints() { return setup.constraints(); }
    public List<RoleModifierBinding<VoteModifier>> voteModifiers() { return modifiers.votes(); }
    public List<RoleModifierBinding<BoardQualificationRule>> boardQualificationRules() { return modifiers.boardQualification(); }
    public List<RoleModifierBinding<DeathInterceptor>> deathInterceptors() { return modifiers.deathInterceptors(); }
    public List<RoleModifierBinding<RegistrationModifier>> registrationModifiers() { return modifiers.registrations(); }
    public List<RoleModifierBinding<LethalImmunityRule>> lethalImmunities() { return modifiers.immunities(); }
    public List<RoleModifierBinding<net.methanium.veiled.game.mechanics.death.rules.LethalReplacementRule>> lethalReplacements() { return modifiers.replacements(); }
    public List<RoleModifierBinding<net.methanium.veiled.game.mechanics.meeting.nomination.NominationModifier>> nominationModifiers() { return modifiers.nominations(); }
    public List<RoleWinRule> winRules() { return victory.winRules(); }
    public List<WinSuppressionRule> winSuppressions() { return victory.suppressions(); }
}
