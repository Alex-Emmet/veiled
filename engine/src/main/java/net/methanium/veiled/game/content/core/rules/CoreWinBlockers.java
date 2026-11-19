package net.methanium.veiled.game.content.core.rules;

import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.content.core.roles.policies.TwinRules;



import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public final class CoreWinBlockers {
    private CoreWinBlockers() {}
    public static List<MatchWinBlockerRule> declarations() {
        return List.of(
            new MatchWinBlockerRule("vendetta_pending", MatchWinBlockerRule.Stage.BEFORE_ROLE_SUPPRESSIONS,
                MatchWinBlockerRule.IgnorePolicy.ALWAYS_EVALUATE, session -> {
                    var active = new ArrayList<WinBlocker>();
                    if (session.selectedRoles().hasPendingRetaliation())
                        active.add(new WinBlocker("vendetta_pending", null, null, null,
                            Set.of(StandardWinRules.GOOD_NO_INSTIGATOR_ID, StandardWinRules.BAD_FINAL_THREE_ID), false, null));
                    return active;
                }),
            new MatchWinBlockerRule("trap_maker_precedes_hunter", MatchWinBlockerRule.Stage.BEFORE_ROLE_SUPPRESSIONS,
                MatchWinBlockerRule.IgnorePolicy.ALWAYS_EVALUATE, session -> {
                    var active = new ArrayList<WinBlocker>();
                    // A received attack is an immediate victory; Hunter's accumulated progress loses this conflict.
                    if (session.players().stream().anyMatch(player -> player.role().functionalDefinition().winRules().stream()
                            .anyMatch(rule -> rule.id().equals("trap_maker_attacked")
                                && (rule.dudPolicy() == net.methanium.veiled.game.content.role.definition.RoleEffectDudPolicy.UNAFFECTED
                                    || !session.statuses().hasFlag(player, net.methanium.veiled.game.mechanics.status.StatusFlag.DUD_ABILITIES))
                                && rule.predicate().matches(new WinRuleContext(session, player, player.role().functionalDefinition())))))
                        active.add(new WinBlocker("trap_maker_precedes_hunter", null, null, null, Set.of("hunter_trophies"), false, null));
                    return active;
                }),
            new MatchWinBlockerRule("twin_veto", MatchWinBlockerRule.Stage.AFTER_ROLE_SUPPRESSIONS,
                MatchWinBlockerRule.IgnorePolicy.ALWAYS_EVALUATE, session -> {
                    var active = new ArrayList<WinBlocker>();
                    session.ledger().factValues(TwinRules.TwinPair.class).stream().forEach(pair -> {
                            var good = session.player(pair.good());
                            var evil = session.player(pair.evil());
                            if (good.alive() && evil.alive() && good.role().definition().id().equals("good_twin")
                                    && evil.role().definition().id().equals("evil_twin"))
                                active.add(new WinBlocker("twin_veto", evil.id(), evil.role().definition().id(),
                                    evil.role().functionalDefinition().id(), Set.of(), true,
                                    net.methanium.veiled.game.history.role.HistoricalIdentity.from(evil)));
                        });
                    return active;
                }));
    }
}
