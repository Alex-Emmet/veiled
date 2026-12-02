package net.methanium.veiled.presentation.recap;

import net.methanium.veiled.game.mechanics.win.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.session.state.*;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameOutcome;
import net.methanium.veiled.game.history.role.HistoricalIdentity;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.role.SuccessionRecord;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.win.model.WinClaim;
import net.methanium.veiled.game.mechanics.win.model.WinDecision;
import net.methanium.veiled.game.mechanics.win.model.WinPriority;
import net.methanium.veiled.presentation.recap.model.ResultContribution;
import org.junit.jupiter.api.Test;

class VictoryStoryProjectorTest {
    @Test void duplicateSelectedClaimsDoNotDuplicateTheDecisiveExplanation() {
        var owner = identity(UUID.randomUUID(), 2, "saint");
        var claim = new WinClaim(Team.BAD, WinPriority.ROLE_OVERRIDE, "saint_executed", "reason", owner.player(), "saint", owner);
        var decision = new WinDecision(new GameOutcome(Team.BAD, claim.ruleId(), "reason"), claim,
            List.of(claim, claim), List.of(), List.of());
        var story = new VictoryStoryProjector().project(decision, 1, new RecapFactIndex(List.of()), 0);
        assertEquals(1, story.subtitles().size());
        assertEquals(1, story.contributions().size());
        assertEquals(List.of("saint_executed"), story.titlePlan().selectedEndingRuleIds());
    }

    @Test void typedMartyrEvidenceAndExecutionProduceOneSubtitle() {
        var owner = identity(UUID.randomUUID(), 2, "martyr");
        var claim = new WinClaim(Team.BAD, WinPriority.ROLE_OVERRIDE, "martyr_executed", "reason", owner.player(), "martyr", owner);
        var context = new net.methanium.veiled.game.history.FactContext(4, net.methanium.veiled.game.session.state.MatchPhase.MEETING, 20);
        var facts = new RecapFactIndex(List.of(
            new RecordedFact<>(1, context, net.methanium.veiled.game.history.life.ExecutionRecord.successful(4, 20, owner.player(),
                new net.methanium.veiled.game.history.role.RoleSnapshot("martyr", Team.BAD, net.methanium.veiled.game.content.role.definition.RoleArchetype.ACCOMPLICE), 3, null)),
            new RecordedFact<>(2, context, new net.methanium.veiled.game.history.outcome.VictoryClaimEvidence("martyr_executed", owner.player(), 2, owner.player(), null, 4L, List.of(1L)))));
        var decision = new WinDecision(new GameOutcome(Team.BAD, claim.ruleId(), "reason"), claim, List.of(claim), List.of(), List.of());
        var story = new VictoryStoryProjector().project(decision, 3, facts, 2);
        assertEquals(1, story.subtitles().size());
        assertEquals(List.of(1L, 2L), story.subtitles().getFirst().supportingFactIds());
        assertEquals("result.veiled.ending.martyr_executed.subtitle", story.subtitles().getFirst().message().key());
    }

    @Test void wrongGenerationEvidenceDoesNotDescribeCurrentHolder() {
        var owner = identity(UUID.randomUUID(), 3, "martyr");
        var claim = new WinClaim(Team.BAD, WinPriority.ROLE_OVERRIDE, "martyr_executed", "reason", owner.player(), "martyr", owner);
        var context = new net.methanium.veiled.game.history.FactContext(4, net.methanium.veiled.game.session.state.MatchPhase.MEETING, 20);
        var facts = new RecapFactIndex(List.of(new RecordedFact<>(1, context,
            new net.methanium.veiled.game.history.outcome.VictoryClaimEvidence("martyr_executed", owner.player(), 1, owner.player(), null, 2L, List.of()))));
        var decision = new WinDecision(new GameOutcome(Team.BAD, claim.ruleId(), "reason"), claim, List.of(claim), List.of(), List.of());
        assertEquals("result.veiled.ending.claim_owner.subtitle", new VictoryStoryProjector().project(decision, 2, facts, 1).subtitles().getFirst().message().key());
    }
    private static HistoricalIdentity identity(UUID player, int generation, String role) {
        return new HistoricalIdentity(player, generation, role, role, role, Team.BAD);
    }

    @Test void authoredInteractionConsumesTheSelectedAcquisitionNotTheLastScarletEvent() {
        var context = new net.methanium.veiled.game.history.FactContext(3, net.methanium.veiled.game.session.state.MatchPhase.MEETING, 30);
        var hitmanBefore = identity(UUID.randomUUID(), 0, "scarlet_woman");
        var hitman = identity(hitmanBefore.player(), 1, "hitman");
        var impBefore = identity(UUID.randomUUID(), 0, "scarlet_woman");
        var imp = identity(impBefore.player(), 1, "imp");
        var claim = new WinClaim(Team.BAD, WinPriority.ROLE_OVERRIDE, "hitman_contract_complete", "reason", hitman.player(), "hitman", hitman);
        var outcome = new GameOutcome(Team.BAD, claim.ruleId(), "reason");
        var decision = new WinDecision(outcome, claim, List.of(claim), List.of(), List.of());
        var facts = new RecapFactIndex(List.of(
            new RecordedFact<>(1, context, new SuccessionRecord(new SuccessionRecord.Ability("scarlet_woman_change"), identity(UUID.randomUUID(), 0, "hitman"), hitmanBefore, hitman, null, null, List.of())),
            new RecordedFact<>(2, context, new SuccessionRecord(new SuccessionRecord.Ability("scarlet_woman_change"), identity(UUID.randomUUID(), 0, "imp"), impBefore, imp, null, null, List.of())),
            new RecordedFact<>(3, context, new net.methanium.veiled.game.history.outcome.MatchOutcomeRecord(outcome, 2, List.of(
                new net.methanium.veiled.game.history.role.PlayerFinalState(imp.player(), true,
                    new net.methanium.veiled.game.history.role.RoleSnapshot("imp", Team.BAD, net.methanium.veiled.game.content.role.definition.RoleArchetype.INSTIGATOR)))))));
        var story = new VictoryStoryProjector().project(decision, 3, facts, 2);
        assertEquals("result.veiled.chain.before_interaction", story.title().key());
        assertEquals("result.veiled.interaction.scarlet_hitman.title", story.titlePlan().templateId());
        assertEquals(List.of(1L, 2L), story.titlePlan().orderedContributionIds());
        assertEquals(2, story.subtitles().stream().filter(subtitle -> subtitle.message().key().equals("result.veiled.modifier.scarlet_succession.subtitle")).count());
    }

    @Test void selectedHolderExcludesAnUnrelatedLaterSuccession() {
        var predecessor = identity(UUID.randomUUID(), 0, "imp");
        var holderBefore = identity(UUID.randomUUID(), 0, "scarlet_woman");
        var holder = identity(holderBefore.player(), 1, "imp");
        var unrelatedBefore = identity(UUID.randomUUID(), 0, "scarlet_woman");
        var unrelated = identity(unrelatedBefore.player(), 1, "imp");
        var facts = new RecapFactIndex(List.of(
            new RecordedFact<>(1, null, new SuccessionRecord(new SuccessionRecord.Ability("imp_succession"), predecessor, holderBefore, holder, null, null, List.of())),
            new RecordedFact<>(2, null, new SuccessionRecord(new SuccessionRecord.Ability("imp_succession"), predecessor, unrelatedBefore, unrelated, null, null, List.of()))));
        var claim = new WinClaim(Team.BAD, WinPriority.STANDARD, "standard_bad_final_three", "reason", holder.player(), "imp");
        var decision = new WinDecision(new GameOutcome(Team.BAD, claim.ruleId(), "reason"), claim, List.of(claim), List.of(), List.of());

        var story = new VictoryStoryProjector().project(decision, 3, facts, 2);
        assertEquals(List.of(1L), story.contributions().stream()
            .filter(event -> event.kind() == ResultContribution.Kind.SUCCESSION).map(ResultContribution::eventId).toList());
        assertEquals(2, story.contributions().size());
    }

    @Test void coDecidersRetainBothSelectedLineages() {
        var context = new net.methanium.veiled.game.history.FactContext(2, net.methanium.veiled.game.session.state.MatchPhase.MEETING, 20);
        var predecessor = identity(UUID.randomUUID(), 0, "imp");
        var firstBefore = identity(UUID.randomUUID(), 0, "scarlet_woman");
        var firstAfter = identity(firstBefore.player(), 1, "imp");
        var secondBefore = identity(UUID.randomUUID(), 0, "poisoner");
        var secondAfter = identity(secondBefore.player(), 1, "imp");
        var first = new WinClaim(Team.BAD, WinPriority.STANDARD, "standard_bad_final_three", "reason",
            firstAfter.player(), "imp", firstAfter);
        var second = new WinClaim(Team.BAD, WinPriority.STANDARD, "standard_bad_final_three", "reason",
            secondAfter.player(), "imp", secondAfter);
        var decision = new WinDecision(new GameOutcome(Team.BAD, first.ruleId(), "reason"), first,
            List.of(first, second), List.of(), List.of());
        var facts = new RecapFactIndex(List.of(
            new RecordedFact<>(1, context, new SuccessionRecord(new SuccessionRecord.Ability("scarlet_woman_change"), predecessor, firstBefore, firstAfter, null, null, List.of())),
            new RecordedFact<>(2, context, new SuccessionRecord(new SuccessionRecord.Ability("imp_succession"), predecessor, secondBefore, secondAfter, null, null, List.of()))));
        var story = new VictoryStoryProjector().project(decision, 3, facts, 2);
        assertEquals(List.of(1L, 2L), story.contributions().stream()
            .filter(event -> event.kind() == ResultContribution.Kind.SUCCESSION).map(ResultContribution::eventId).toList());
        assertFalse(story.edges().stream().anyMatch(edge -> edge.relationship()
            == net.methanium.veiled.presentation.recap.model.ResultEdge.Relationship.PRESERVED_LINEAGE));
    }

    @Test void withdrawnUnrelatedBlockerStaysOutOfSummary() {
        var context = new net.methanium.veiled.game.history.FactContext(2, net.methanium.veiled.game.session.state.MatchPhase.MEETING, 20);
        var owner = identity(UUID.randomUUID(), 0, "mayor");
        var blocker = new net.methanium.veiled.game.mechanics.win.rules.WinBlocker("mayor_hold", owner.player(), "mayor", "mayor",
            java.util.Set.of("general_deadline"), false, owner);
        var blocked = new WinClaim(Team.BAD, WinPriority.ROLE_OVERRIDE, "general_deadline", "reason", UUID.randomUUID(), "general");
        var selected = new WinClaim(Team.BAD, WinPriority.ROLE_OVERRIDE, "saint_executed", "reason", UUID.randomUUID(), "saint");
        var decision = new WinDecision(new GameOutcome(Team.BAD, selected.ruleId(), "reason"), selected,
            List.of(selected), List.of(), List.of());
        var facts = new RecapFactIndex(List.of(
            new RecordedFact<>(1, context, new net.methanium.veiled.game.mechanics.win.model.WinTraceFact(
                net.methanium.veiled.game.mechanics.win.model.WinTraceFact.Kind.CLAIM_BLOCKED, blocker, blocked)),
            new RecordedFact<>(2, context, new net.methanium.veiled.game.mechanics.win.model.WinTraceFact(
                net.methanium.veiled.game.mechanics.win.model.WinTraceFact.Kind.CLAIM_WITHDRAWN, blocker, blocked))));
        var story = new VictoryStoryProjector().project(decision, 3, facts, 2);
        assertEquals(List.of("saint_executed"), story.contributions().stream().map(ResultContribution::presentationId).toList());
    }

    @Test void decisiveClaimsExistWithoutLineage() {
        var first = new WinClaim(Team.BAD, WinPriority.ROLE_OVERRIDE, "saint_executed", "reason", UUID.randomUUID(), "saint");
        var second = new WinClaim(Team.BAD, WinPriority.ROLE_OVERRIDE, "mastermind_execution", "reason", UUID.randomUUID(), "mastermind");
        var decision = new WinDecision(new GameOutcome(Team.BAD, first.ruleId(), "reason"), first, List.of(first, second), List.of(), List.of());
        var story = new VictoryStoryProjector().project(decision, 1, new RecapFactIndex(List.of()), 0);
        assertEquals(2, story.contributions().size());
        assertEquals(1, story.edges().size());
        assertEquals(2, story.subtitles().size());
    }

    @Test void scarletImpAndSnakeCharmerRemainInOrderBeforeMartyrEnding() {
        var context = new net.methanium.veiled.game.history.FactContext(2, net.methanium.veiled.game.session.state.MatchPhase.MEETING, 20);
        var original = identity(UUID.randomUUID(), 1, "imp");
        var scarlet = identity(UUID.randomUUID(), 1, "scarlet_woman");
        var inherited = identity(scarlet.player(), 2, "imp");
        var nextBefore = identity(UUID.randomUUID(), 1, "poisoner");
        var next = identity(nextBefore.player(), 2, "imp");
        var charmerBefore = identity(UUID.randomUUID(), 1, "snake_charmer");
        var charmerAfter = identity(charmerBefore.player(), 2, "imp");
        var formerAfter = identity(next.player(), 3, "lunatic");
        var martyr = UUID.randomUUID();
        var claim = new WinClaim(Team.BAD, WinPriority.ROLE_OVERRIDE, "martyr_executed", "reason", martyr, "martyr");
        var outcome = new GameOutcome(Team.BAD, claim.ruleId(), "reason");
        var decision = new WinDecision(outcome, claim, List.of(claim), List.of(), List.of());
        var facts = new RecapFactIndex(List.of(
            new RecordedFact<>(1, context, new SuccessionRecord(new SuccessionRecord.Ability("scarlet_woman_change"), original, scarlet, inherited, null, null, List.of())),
            new RecordedFact<>(2, context, new SuccessionRecord(new SuccessionRecord.Ability("imp_succession"), inherited, nextBefore, next, null, null, List.of())),
            new RecordedFact<>(3, context, new net.methanium.veiled.game.history.role.PairedRoleTransitionRecord(UUID.randomUUID(),
                "snake_charmer_choose", charmerBefore, charmerAfter, next, formerAfter, List.of())),
            new RecordedFact<>(4, context, net.methanium.veiled.game.history.life.ExecutionRecord.successful(2, 20, martyr,
                new net.methanium.veiled.game.history.role.RoleSnapshot("martyr", Team.BAD, net.methanium.veiled.game.content.role.definition.RoleArchetype.ACCOMPLICE), 1, null)),
            new RecordedFact<>(5, context, new net.methanium.veiled.game.history.outcome.MatchOutcomeRecord(outcome, 4, List.of(
                new net.methanium.veiled.game.history.role.PlayerFinalState(charmerAfter.player(), true,
                    new net.methanium.veiled.game.history.role.RoleSnapshot("imp", Team.BAD, net.methanium.veiled.game.content.role.definition.RoleArchetype.INSTIGATOR)))))));
        var story = new VictoryStoryProjector().project(decision, 5, facts, 4);
        assertEquals(List.of("scarlet_succession", "imp_succession", "snake_charm", "martyr_executed"),
            story.contributions().stream().map(ResultContribution::presentationId).toList());
        assertEquals(List.of(1L, 2L, 3L), story.titlePlan().orderedContributionIds());
        assertEquals("result.veiled.chain.sequence", story.title().key());
        assertTrue(story.subtitles().stream().anyMatch(subtitle -> subtitle.message().key().equals("result.veiled.ending.martyr_executed.subtitle")));
        assertEquals(charmerBefore, story.contributions().get(2).subjects().getFirst());
        RecapPresentationRegistry.validate(story.title());
        story.subtitles().forEach(subtitle -> RecapPresentationRegistry.validate(subtitle.message()));
        var recap = new net.methanium.veiled.presentation.recap.model.MatchRecap(UUID.randomUUID(), 1,
            new net.methanium.veiled.presentation.recap.model.RecapBounds(4, 5), Team.BAD, false, List.of(), story, List.of());
        assertEquals(recap, net.methanium.veiled.network.recap.RecapCodec.decode(net.methanium.veiled.network.recap.RecapCodec.encode(recap)));
    }
}
