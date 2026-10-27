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
        Set<String> suppressed = collectSuppressions().stream()
            .filter(rule -> !ignoredSuppressionIds.contains(rule.id()))
            .flatMap(rule -> rule.suppressedRuleIds().stream()).collect(Collectors.toSet());
        var claims = collectClaims(suppressed);
        return resolveClaims(claims.stream()
            .filter(claim -> !net.methanium.veiled.game.core.CoreProposedRoleRules.twinsVeto(claim, session)).toList());
    }

    private Optional<GameOutcome> resolveClaims(List<WinClaim> claims) {
        if (claims.isEmpty()) return Optional.empty();
        int priority = claims.stream().mapToInt(claim -> claim.priority().value()).max().orElseThrow();
        List<WinClaim> highest = claims.stream().filter(claim -> claim.priority().value() == priority).toList();
        Set<Team> teams = highest.stream().map(WinClaim::winningTeam).collect(Collectors.toSet());
        if (teams.size() != 1) throw new WinRuleConflictException(highest);
        WinClaim reason = highest.getFirst();
        return Optional.of(new GameOutcome(teams.iterator().next(), reason.ruleId(), reason.descriptionTranslationKey()));
    }

    private List<WinSuppressionRule> collectSuppressions() {
        List<WinSuppressionRule> active = new ArrayList<>();
        for (GamePlayer player : session.players()) {
            RoleDefinition role = player.role().functionalDefinition();
            WinRuleContext context = new WinRuleContext(session, player, role);
            for (WinSuppressionRule rule : role.winSuppressions()) {
                if (!roleEffectActive(player, rule.dudPolicy())) continue;
                if (rule.predicate().matches(context)) active.add(rule);
            }
        }
        return active;
    }

    private List<WinClaim> collectClaims(Set<String> suppressed) {
        List<WinClaim> claims = new ArrayList<>();
        for (GlobalWinRule rule : StandardWinRules.globalRules()) {
            if (!suppressed.contains(rule.id()) && rule.predicate().test(session)) {
                claims.add(new WinClaim(rule.winningTeam(), rule.priority(), rule.id(),
                    rule.descriptionTranslationKey(), null, null));
            }
        }
        for (GamePlayer player : session.players()) {
            RoleDefinition role = player.role().functionalDefinition();
            WinRuleContext context = new WinRuleContext(session, player, role);
            for (RoleWinRule rule : role.winRules()) {
                if (!roleEffectActive(player, rule.dudPolicy())) continue;
                if (suppressed.contains(rule.id()) || !rule.predicate().matches(context)) continue;
                claims.add(new WinClaim(WinRecipients.resolve(rule.recipient(), context), rule.priority(),
                    rule.id(), rule.descriptionTranslationKey(), player.id(), role.id()));
            }
        }
        claims.addAll(session.committedEffects().activeWinClaims());
        return claims;
    }

    private boolean roleEffectActive(GamePlayer player, RoleEffectDudPolicy policy) {
        return policy == RoleEffectDudPolicy.UNAFFECTED
            || !session.statuses().hasFlag(player, StatusFlag.DUD_ABILITIES);
    }
}
