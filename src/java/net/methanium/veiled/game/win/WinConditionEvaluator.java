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

public final class WinConditionEvaluator {
    private final GameSession session;

    public WinConditionEvaluator(GameSession session) { this.session = session; }

    public Optional<GameOutcome> evaluate() {
        Set<String> suppressed = collectSuppressions().stream()
            .flatMap(rule -> rule.suppressedRuleIds().stream()).collect(Collectors.toSet());
        List<WinClaim> claims = collectClaims(suppressed);
        if (claims.isEmpty()) return Optional.empty();
        int priority = claims.stream().mapToInt(claim -> claim.priority().value()).max().orElseThrow();
        List<WinClaim> highest = claims.stream().filter(claim -> claim.priority().value() == priority).toList();
        Set<Team> teams = highest.stream().map(WinClaim::winningTeam).collect(Collectors.toSet());
        if (teams.size() != 1) throw new WinRuleConflictException(highest);
        WinClaim reason = highest.getFirst();
        return Optional.of(new GameOutcome(teams.iterator().next(), reason.ruleId(), reason.descriptionTranslationKey()));
    }

    public boolean wouldRuleProduceOutcome(String ruleId, Set<String> ignoredSuppressionIds) {
        Set<String> suppressed = collectSuppressions().stream()
            .filter(rule -> !ignoredSuppressionIds.contains(rule.id()))
            .flatMap(rule -> rule.suppressedRuleIds().stream()).collect(Collectors.toSet());
        return collectClaims(suppressed).stream().anyMatch(claim -> claim.ruleId().equals(ruleId));
    }

    private List<WinSuppressionRule> collectSuppressions() {
        List<WinSuppressionRule> active = new ArrayList<>();
        for (GamePlayer player : session.players()) {
            RoleDefinition role = player.role().definition();
            WinRuleContext context = new WinRuleContext(session, player, role);
            for (WinSuppressionRule rule : role.winSuppressions()) {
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
            RoleDefinition role = player.role().definition();
            WinRuleContext context = new WinRuleContext(session, player, role);
            for (RoleWinRule rule : role.winRules()) {
                if (suppressed.contains(rule.id()) || !rule.predicate().matches(context)) continue;
                claims.add(new WinClaim(WinRecipients.resolve(rule.recipient(), context), rule.priority(),
                    rule.id(), rule.descriptionTranslationKey(), player.id(), role.id()));
            }
        }
        return claims;
    }
}
