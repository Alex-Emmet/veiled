package net.methanium.veiled.journal;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.information.Observation;
import net.methanium.veiled.game.role.RoleRegistry;

public final class NarrativeDossierRenderer {
    public String render(GameSession session) {
        Map<UUID, String> names = new LinkedHashMap<>();
        session.playersBySeat().forEach(player -> names.put(player.id(), session.playerName(player.id())));
        return render(new NarrativeDossierBuilder(session, session.ledger()).build(), new JournalFormatter(names));
    }

    public String render(NarrativeDossier dossier, JournalFormatter format) {
        StringBuilder text = new StringBuilder("# Veiled post-game narrative dossier\n\n")
            .append("## Narrator rules\n\n").append(NarratorInstructions.POST_GAME).append("\n\n")
            .append("## Public match setup\n\n").append(dossier.publicSetup()).append("\n\n")
            .append("## Post-game player truth\n\n");
        for (var player : dossier.players()) {
            text.append(format.player(player.player())).append("\nStarting actual role: ")
                .append(format.role(player.actualRole().roleId())).append("\nApparent role: ")
                .append(format.role(player.apparentRole().roleId())).append('\n');
            if (dossier.outcome() != null) dossier.outcome().players().stream()
                .filter(finalState -> finalState.player().equals(player.player())).findFirst()
                .ifPresent(finalState -> text.append("Final role: ").append(format.role(finalState.actualRole().roleId()))
                    .append("\nFinal state: ").append(finalState.alive() ? "alive" : "dead").append('\n'));
            text.append('\n');
        }
        text.append("## Relevant role descriptions\n\n");
        dossier.relevantRoleIds().stream().sorted().forEach(roleId -> {
            try {
                var role = RoleRegistry.get(roleId);
                text.append(format.roleIdentity(role)).append(" - ")
                    .append(EnglishCatalog.text(role.descriptionTranslationKey())).append('\n');
            } catch (RuntimeException ignored) { }
        });
        text.append("\n## Private information received\n\n");
        for (InformationExplanation information : dossier.information()) {
            text.append("### Fact #").append(information.factId()).append("\n\nRecipient: ")
                .append(format.player(information.recipient())).append("\nSource: ")
                .append(information.sourceAbilityId() == null ? "unspecified" : EnglishCatalog.abilityName(information.sourceAbilityId()))
                .append("\nRecipient's post-game actual starting role: ")
                .append(dossier.players().stream().filter(player -> player.player().equals(information.recipient()))
                    .findFirst().map(player -> format.role(player.actualRole().roleId())).orElse("not recorded"))
                .append("\nMechanical result: ").append(format.informationValue(information.mechanicalValue()))
                .append("\nDelivered result: ").append(format.informationValue(information.deliveredValue()))
                .append("\nInformation dysfunction: ")
                .append(information.provenance().unreliabilityCauses().isEmpty() ? "none" : information.provenance().unreliabilityCauses())
                .append("\nKnowledge boundary: ").append(information.knowledgeBoundary()).append('\n');
            for (var registration : information.provenance().registrations()) {
                text.append("Registration used: ").append(format.player(registration.subject())).append(" actual ")
                    .append(registrationIdentity(registration.actualIdentity(), format)).append(", registered ")
                    .append(registrationIdentity(registration.registeredIdentity(), format)).append(" for this query.\n");
            }
            text.append('\n');
        }
        for (RecordedFact<?> fact : dossier.timeline()) {
            if (fact.value() instanceof net.methanium.veiled.game.history.KnowledgeGrantRecord grant) {
                text.append("### Fact #").append(fact.id()).append(": direct knowledge grant\n\nRecipient: ")
                    .append(format.player(grant.recipient())).append("\nSource: ")
                    .append(EnglishCatalog.abilityName(grant.sourceAbilityId())).append("\nDelivered: ")
                    .append(format.informationValue(grant.entry().value())).append("\nKnowledge boundary: ")
                    .append(new KnowledgeBoundaryRenderer().describe(grant.entry().value())).append("\n\n");
            }
        }
        text.append("## Chronological match facts\n\n");
        for (RecordedFact<?> fact : dossier.timeline()) {
            text.append("Fact #").append(fact.id()).append(" (round ").append(fact.context().round())
                .append(", ").append(fact.context().phase()).append("): ").append(describe(fact.value(), format)).append('\n');
        }
        text.append("\n## Deterministic story threads\n\n");
        for (StoryThread thread : dossier.storyThreads()) {
            text.append("- [").append(thread.relationship()).append("] ").append(thread.narratorHint()).append('\n');
        }
        if (dossier.outcome() != null) {
            text.append("\n## Outcome\n\nWinning rule: `").append(dossier.outcome().outcome().ruleId()).append("`\n")
                .append("Victory evaluation occurred after fact #").append(dossier.outcome().evaluatedAfterFactId())
                .append(".\nLiving players:\n");
            for (var player : dossier.outcome().players()) if (player.alive()) {
                text.append("- ").append(format.player(player.player())).append(": ")
                    .append(format.roleIdentity(RoleRegistry.get(player.actualRole().roleId()))).append('\n');
            }
            text.append(dossier.outcome().outcome().winningTeam()).append(" wins.\n");
            if (dossier.outcome().outcome().reasonTranslationKey() != null)
                text.append("Rule result: ").append(EnglishCatalog.text(dossier.outcome().outcome().reasonTranslationKey())).append('\n');
        }
        return text.toString();
    }

    private static String describe(Object value, JournalFormatter format) {
        if (value instanceof Observation observation) return format.player(observation.observer())
            + " received " + format.informationValue(observation.deliveredValue());
        if (value instanceof net.methanium.veiled.game.history.VoteOutcomeRecord vote)
            return "Nomination #" + vote.nominationId() + " for " + format.player(vote.nominee()) + " received "
                + vote.yesVotes() + " effective YES, " + vote.requiredVotes() + " required, qualification score "
                + vote.qualificationScore() + ", placement score " + vote.placementScore() + ", qualified " + vote.qualified();
        if (value instanceof net.methanium.veiled.game.history.NominationRecord nomination)
            return format.player(nomination.nominator()) + " nominated " + format.player(nomination.nominee())
                + " (nomination #" + nomination.nominationId() + ")";
        if (value instanceof net.methanium.veiled.game.history.VoteRecord vote)
            return format.player(vote.voter()) + " voted " + vote.lockedIntent() + " on nomination #"
                + vote.nominationId() + " for " + format.player(vote.nominee()) + "; effective YES=" + vote.effectiveYes()
                + ", ghost vote=" + vote.consumedDeadYes();
        if (value instanceof net.methanium.veiled.game.history.ExecutionRecord execution)
            return format.player(execution.player()) + " was executed (death batch #" + execution.deathBatchId() + ")";
        if (value instanceof net.methanium.veiled.game.death.DeathRecord death)
            return format.player(death.victim()) + " died from " + death.cause() + " (death batch #" + death.batchId() + ")";
        if (value instanceof net.methanium.veiled.game.history.RoleChangeRecord change)
            return format.player(change.player()) + " changed role from " + format.role(change.previousRole())
                + " to " + format.role(change.newRole());
        if (value instanceof net.methanium.veiled.game.history.AbilityDecisionRecord decision)
            return format.player(decision.actor()) + " " + decision.kind().toString().toLowerCase() + " " + decision.abilityId()
                + (decision.target() == null ? "" : " targeting " + format.target(decision.target()));
        if (value instanceof net.methanium.veiled.game.history.KnowledgeGrantRecord grant)
            return format.player(grant.recipient()) + " received a direct knowledge grant from " + grant.sourceAbilityId();
        if (value instanceof net.methanium.veiled.game.history.PublicActionRecord action)
            return format.player(action.actor()) + " used " + EnglishCatalog.abilityName(action.abilityId())
                + " targeting " + format.target(action.target());
        if (value instanceof net.methanium.veiled.game.history.NightLethalAttemptRecord attempt)
            return format.player(attempt.actor()) + " targeted " + format.player(attempt.target()) + " with "
                + EnglishCatalog.abilityName(attempt.abilityId());
        if (value instanceof net.methanium.veiled.game.history.NightProtectionRecord protection)
            return format.player(protection.actor()) + " protected " + format.player(protection.target()) + " with "
                + EnglishCatalog.abilityName(protection.abilityId());
        if (value instanceof net.methanium.veiled.game.history.NightStatusApplicationRecord status)
            return format.player(status.actor()) + " applied " + status.statusId() + " to " + format.player(status.target())
                + " using " + EnglishCatalog.abilityName(status.abilityId());
        if (value instanceof net.methanium.veiled.game.history.MeetingRecord meeting)
            return "Meeting completed with " + meeting.executionCount() + " executions";
        if (value instanceof net.methanium.veiled.game.history.PlayerInitialState player)
            return player.username() + " began as " + format.role(player.actualRole().roleId())
                + " (apparent role " + format.role(player.apparentRole().roleId()) + ")";
        if (value instanceof net.methanium.veiled.game.history.MatchOutcomeRecord outcome)
            return "Victory evaluation: " + outcome.outcome().ruleId() + " awarded " + outcome.outcome().winningTeam()
                + " the win after fact #" + outcome.evaluatedAfterFactId();
        if (value instanceof net.methanium.veiled.game.history.GrimoireOpportunityRecord opportunity)
            return format.player(opportunity.actor()) + " could inspect " + EnglishCatalog.abilityName(opportunity.abilityId())
                + " with legal targets " + JournalFormatter.join(opportunity.legalTargets().stream()
                    .map(format::target).toList());
        return value.toString();
    }

    private static String registrationIdentity(
            net.methanium.veiled.game.information.registration.RegistrationIdentity identity,
            JournalFormatter format) {
        return format.role(identity.roleId()) + " [" + format.team(identity.team()) + ", "
            + format.archetype(identity.archetype()) + "]";
    }
}
