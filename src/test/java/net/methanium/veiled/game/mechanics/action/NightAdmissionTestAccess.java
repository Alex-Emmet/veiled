package net.methanium.veiled.game.mechanics.action;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.action.intent.LockedNightAction;
import net.methanium.veiled.game.mechanics.action.intent.NightSelection;
import net.methanium.veiled.game.session.state.GameSession;

public final class NightAdmissionTestAccess {
    private NightAdmissionTestAccess() {}
    public static net.methanium.veiled.game.mechanics.action.night.NightPreparation preparation(GameSession session) {
        var resolver = new net.methanium.veiled.game.mechanics.action.resolution.NightResolver(session,
            new net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor(session), session.effects());
        return session.actions().prepareNight(resolver);
    }
    public static net.methanium.veiled.game.mechanics.action.resolution.NightResolver advancePreparation(
            GameSession session, net.methanium.veiled.game.mechanics.action.resolution.EffectResolver effects) {
        var resolver = new net.methanium.veiled.game.mechanics.action.resolution.NightResolver(session,
            new net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor(session), effects);
        var preparation = session.actions().prepareNight(resolver);
        preparation.advance();
        preparation.advance();
        return resolver;
    }
    public static Map<UUID, AbilityIntent> lockAllAndSnapshot(GameSession session) {
        return session.actions().decisionCoordinator().lockAllAndSnapshot();
    }
    public static List<NightSelection> freeze(GameSession session) { return session.actions().decisionCoordinator().freeze(); }
    public static List<LockedNightAction> admit(GameSession session, List<NightSelection> selections) {
        return session.actions().decisionCoordinator().admit(selections);
    }
    public static void commit(GameSession session, LockedNightAction action) { session.actions().decisionCoordinator().commit(action); }
}
