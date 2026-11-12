package net.methanium.veiled.game.win;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import net.methanium.veiled.game.GameOutcome;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.role.RoleEffectDudPolicy;
import net.methanium.veiled.game.status.StatusFlag;

public final class WinConditionEvaluator {
    private final GameSession session;

    public WinConditionEvaluator(GameSession session) { this.session = session; }

    public Optional<GameOutcome> evaluate() {
        return evaluateIgnoringSuppressions(Set.of());
    }

    public Optional<GameOutcome> evaluateIgnoringSuppressions(Set<String> ignoredSuppressionIds) {
        return evaluateDetailed(ignoredSuppressionIds).decision().map(WinDecision::outcome);
    }

    public WinEvaluation evaluateDetailed(Set<String> ignoredSuppressionIds) {
        List<WinBlocker> blockers = collectBlockers(ignoredSuppressionIds);
        List<WinClaim> ordinary = collectClaims();
        List<WinClaim> candidates = new ArrayList<>(ordinary);
        candidates.addAll(session.committedEffects().activeWinClaims());
        candidates.addAll(session.choices().claims());
        List<WinClaim> eligible = new ArrayList<>();
        List<BlockedWinClaim> blocked = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            WinClaim claim = candidates.get(i);
            boolean suppressible = i < ordinary.size();
            List<WinBlocker> applicable = blockers.stream().filter(blocker ->
                blocker.allGoodClaims() && claim.winningTeam() == Team.GOOD
                || suppressible && !blocker.allGoodClaims() && blocker.suppressedRuleIds().contains(claim.ruleId())).toList();
            if (applicable.isEmpty()) eligible.add(claim);
            else blocked.add(new BlockedWinClaim(claim, applicable));
        }
        return new WinEvaluation(candidates, blockers, blocked, resolveClaims(eligible, blocked));
    }

    private Optional<WinDecision> resolveClaims(List<WinClaim> claims, List<BlockedWinClaim> blocked) {
        if (claims.isEmpty()) return Optional.empty();
        int priority = claims.stream().mapToInt(claim -> claim.priority().value()).max().orElseThrow();
        List<WinClaim> highest = claims.stream().filter(claim -> claim.priority().value() == priority).toList();
        Set<Team> teams = highest.stream().map(WinClaim::winningTeam).collect(Collectors.toSet());
        if (teams.size() != 1) throw new WinRuleConflictException(highest);
        WinClaim reason = highest.getFirst();
        GameOutcome outcome = new GameOutcome(teams.iterator().next(), reason.ruleId(), reason.descriptionTranslationKey());
        return Optional.of(new WinDecision(outcome, reason, highest,
            claims.stream().filter(claim -> claim.priority().value() < priority).toList(), blocked));
    }

    private List<WinBlocker> collectBlockers(Set<String> ignored) {
        List<WinBlocker> active = new ArrayList<>();
        if (session.selectedRoles().hasPendingRetaliation())
            active.add(new WinBlocker("vendetta_pending", null, null, null,
                Set.of(StandardWinRules.GOOD_NO_INSTIGATOR_ID, StandardWinRules.BAD_FINAL_THREE_ID), false, null));
        // A received attack is an immediate victory; Hunter's accumulated progress loses this conflict.
        if (session.players().stream().anyMatch(player -> player.role().functionalDefinition().winRules().stream()
                .anyMatch(rule -> rule.id().equals("trap_maker_attacked")
                    && roleEffectActive(player, rule.dudPolicy())
                    && rule.predicate().matches(new WinRuleContext(session, player, player.role().functionalDefinition())))))
            active.add(new WinBlocker("trap_maker_precedes_hunter", null, null, null, Set.of("hunter_trophies"), false, null));
        for (GamePlayer player : session.players()) {
            RoleDefinition role = player.role().functionalDefinition();
            WinRuleContext context = new WinRuleContext(session, player, role);
            for (WinSuppressionRule rule : role.winSuppressions()) {
                if (!roleEffectActive(player, rule.dudPolicy())) continue;
                if (!ignored.contains(rule.id()) && rule.predicate().matches(context))
                    active.add(new WinBlocker(rule.id(), player.id(), player.role().definition().id(), role.id(),
                        rule.suppressedRuleIds(), false, net.methanium.veiled.game.history.HistoricalIdentity.from(player)));
            }
        }
        session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(net.methanium.veiled.game.core.CoreProposedRoleRules.TwinPair.class::isInstance)
            .map(net.methanium.veiled.game.core.CoreProposedRoleRules.TwinPair.class::cast).forEach(pair -> {
                var good = session.player(pair.good());
                var evil = session.player(pair.evil());
                if (good.alive() && evil.alive() && good.role().definition().id().equals("good_twin")
                        && evil.role().definition().id().equals("evil_twin"))
                    active.add(new WinBlocker("twin_veto", evil.id(), evil.role().definition().id(),
                        evil.role().functionalDefinition().id(), Set.of(), true,
                        net.methanium.veiled.game.history.HistoricalIdentity.from(evil)));
            });
        return active;
    }

    private List<WinClaim> collectClaims() {
        List<WinClaim> claims = new ArrayList<>();
        for (GlobalWinRule rule : StandardWinRules.globalRules()) {
            if (rule.predicate().test(session)) {
                claims.add(new WinClaim(rule.winningTeam(), rule.priority(), rule.id(),
                    rule.descriptionTranslationKey(), null, null));
            }
        }
        for (GamePlayer player : session.players()) {
            RoleDefinition role = player.role().functionalDefinition();
            WinRuleContext context = new WinRuleContext(session, player, role);
            for (RoleWinRule rule : role.winRules()) {
                if (!roleEffectActive(player, rule.dudPolicy())) continue;
                if (!rule.predicate().matches(context)) continue;
                claims.add(new WinClaim(WinRecipients.resolve(rule.recipient(), context), rule.priority(),
                    rule.id(), rule.descriptionTranslationKey(), player.id(), role.id(),
                    net.methanium.veiled.game.history.HistoricalIdentity.from(player)));
            }
        }
        return claims;
    }

    private boolean roleEffectActive(GamePlayer player, RoleEffectDudPolicy policy) {
        return policy == RoleEffectDudPolicy.UNAFFECTED
            || !session.statuses().hasFlag(player, StatusFlag.DUD_ABILITIES);
    }
}
