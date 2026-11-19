package net.methanium.veiled.game.session.state;


import java.util.UUID;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.session.error.GameRuleException;

public final class SessionPlayerActions {
    private final GameSession session;

    SessionPlayerActions(GameSession session) { this.session = session; }

    private void requireStableResolution() {
        if (!session.resolution().stable()) throw new GameRuleException("RESOLUTION_UNSETTLED");
    }

    private void requireStableParticipant(UUID actor) {
        session.requirePlayerInputs();
        requireStableResolution();
        session.requireParticipant(actor);
    }

    void nominate(UUID nominator, UUID nominee) {
        requireStableParticipant(nominator);
        session.meeting().nominate(nominator, nominee);
    }

    void callEarlyEnd(UUID caller) {
        requireStableParticipant(caller);
        session.meeting().callEarlyEnd(caller);
    }

    void selectAbility(UUID actor, UUID abilityInstance, AbilityTarget target) {
        requireStableParticipant(actor);
        session.views().mutate(() -> {
            if (session.collectiveNightActions().handles(abilityInstance)) {
                session.collectiveNightActions().select(actor, abilityInstance, target);
                session.views().publish(actor);
            } else if (session.actions().select(actor, abilityInstance, target) == net.methanium.veiled.game.mechanics.action.intent.ActionOutcome.PUBLIC) {
                session.views().publishAll();
            } else {
                session.views().publish(actor);
            }
        });
    }

    void clearNightDecision(UUID actor, UUID abilityInstance) {
        requireStableParticipant(actor);
        session.views().mutate(() -> {
            if (session.collectiveNightActions().handles(abilityInstance)) session.collectiveNightActions().clear(actor, abilityInstance);
            else session.actions().clearNightDecision(actor, abilityInstance);
            session.views().publish(actor);
        });
    }

    void passAbility(UUID actor, UUID abilityInstance) {
        requireStableParticipant(actor);
        if (session.collectiveNightActions().handles(abilityInstance)) throw new GameRuleException("ABILITY_REQUIRES_CHOICE");
        session.views().mutate(() -> {
            session.actions().passNightAbility(actor, abilityInstance);
            session.views().publish(actor);
        });
    }

    public void confirmNightResponse(UUID actor, int round, long revision) {
        requireStableParticipant(actor);
        session.views().mutate(() -> session.nightResponses().confirm(actor, round, revision));
    }

    void answerPrompt(UUID playerId, UUID promptId, AbilityTarget target) {
        session.requirePlayerInputs();
        session.requireParticipant(playerId);
        session.views().mutate(() -> {
            if (session.choices().contains(promptId)) {
                session.choices().confirm(playerId, promptId, target);
                session.resolution().pump();
            } else session.prompts().answer(playerId, promptId, target);
            session.views().publishAll();
        });
    }

    void skipPrompt(UUID playerId, UUID promptId) {
        session.requirePlayerInputs();
        session.requireParticipant(playerId);
        session.views().mutate(() -> {
            session.prompts().skip(playerId, promptId);
            session.views().publishAll();
        });
    }
    public boolean shopMutationsAllowed(UUID playerId, boolean physicalAccess) {
        return physicalAccess && session.findPlayer(playerId) != null && !session.paused() && !session.finished() && !session.resolution().evaluating()
            && session.resolution().status() != net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.FAILED
            && session.phase() != MatchPhase.STARTING && session.phase() != MatchPhase.GAME_END;
    }

    public net.methanium.veiled.game.items.economy.ShopReceipt placeShopOrder(UUID playerId, UUID requestId,
            String productId, int expectedPrice, boolean physicalAccess) {
        if (!shopMutationsAllowed(playerId, physicalAccess)) throw new net.methanium.veiled.game.items.economy.ShopPurchaseException(
            net.methanium.veiled.game.items.economy.ShopFailureCode.SHOP_UNAVAILABLE);
        return session.shop().placeOrder(playerId, requestId, productId, session.round(), true, expectedPrice);
    }

    public net.methanium.veiled.game.items.economy.ShopReceipt cancelShopOrder(UUID playerId, UUID orderId, boolean physicalAccess) {
        if (!shopMutationsAllowed(playerId, physicalAccess)) throw new net.methanium.veiled.game.items.economy.ShopPurchaseException(
            net.methanium.veiled.game.items.economy.ShopFailureCode.SHOP_UNAVAILABLE);
        return session.shop().cancelOrder(playerId, orderId);
    }

}
