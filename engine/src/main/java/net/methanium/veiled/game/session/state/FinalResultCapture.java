package net.methanium.veiled.game.session.state;

import java.util.HashMap;
import java.util.LinkedHashMap;
import net.methanium.veiled.game.content.role.definition.RoleDisplay;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.history.output.FinalResultSnapshot;
import net.methanium.veiled.game.history.role.PlayerFinalState;
import net.methanium.veiled.game.history.role.PlayerInitialState;

final class FinalResultCapture {
    private FinalResultCapture() {}

    static FinalResultSnapshot capture(GameSession session) {
        var ledger = session.ledger();
        var outcome = ledger.outcome().orElse(null);
        var initial = new HashMap<java.util.UUID, PlayerInitialState>();
        ledger.initialPlayers().forEach(player -> initial.put(player.player(), player));
        var finalStates = new HashMap<java.util.UUID, PlayerFinalState>();
        if (outcome != null) outcome.players().forEach(player -> finalStates.put(player.player(), player));
        var players = session.playersBySeat().stream().map(player -> {
            var start = initial.get(player.id());
            var end = finalStates.get(player.id());
            String currentRole = player.role() == null ? "unassigned" : player.role().definition().id();
            return new FinalResultSnapshot.Player(player.id(), start == null ? session.playerName(player.id()) : start.username(),
                start == null ? player.seatIndex() : start.seat(), start == null ? currentRole : start.actualRole().roleId(),
                end == null ? currentRole : end.actualRole().roleId(), end == null
                    ? player.role() == null ? Team.NEUTRAL : player.effectiveTeam() : end.actualRole().team(),
                end == null ? player.alive() : end.alive(), start == null ? null : start.actualRole(),
                start == null ? null : start.apparentRole(), end == null ? null : end.actualRole());
        }).toList();
        var roles = session.content().allRoles().stream().map(role -> new FinalResultSnapshot.Role(role.id(),
            role.nameTranslationKey(), role.timingTranslationKey(), role.abilityTranslationKey(), role.afterDeathTranslationKey(),
            role.team(), role.archetype(), RoleDisplay.archetype(role.id(), role.archetype().name()))).toList();
        var settings = new LinkedHashMap<String, String>();
        for (var setting : net.methanium.veiled.config.settings.GameSettingCatalog.all())
            settings.put(setting.id(), setting.format(setting.configuredValue(session.config())));
        var mayor = net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters.MAYOR_REDIRECT;
        var shabaloth = net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters.SHABALOTH_REVIVE;
        settings.put("chance.mayor_redirect", mayor.numerator() + "/" + mayor.denominator());
        settings.put("chance.shabaloth_revive", shabaloth.numerator() + "/" + shabaloth.denominator());
        long outcomeFactId = ledger.facts(net.methanium.veiled.game.history.outcome.MatchOutcomeRecord.class).stream()
            .mapToLong(net.methanium.veiled.game.history.RecordedFact::id).findFirst().orElse(0);
        return new FinalResultSnapshot(session.matchId().value(), outcome == null ? 0 : outcome.evaluatedAfterFactId(),
            ledger.latestFactId(), outcomeFactId, session.committedWinDecision(), players, roles, settings, session.publicRosterCounts());
    }
}
