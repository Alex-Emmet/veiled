package net.methanium.veiled.network.projection.gameplay;

import net.methanium.veiled.game.mechanics.choice.ChoiceInputClose;
import net.methanium.veiled.game.mechanics.choice.DeferredChoiceService;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.network.view.gameplay.participant.ChoiceDeadlineView;

final class ChoiceDeadlineProjector {
    private ChoiceDeadlineProjector() {}

    static ChoiceDeadlineView project(GameSession session, DeferredChoiceService.Obligation choice) {
        if (choice.state() != DeferredChoiceService.State.OPEN
                || !(choice.timing().inputClose() instanceof ChoiceInputClose.AtDeadline)) return null;

        String expiry = "gui.veiled.choice.expiry.automatic";
        if (choice.fallbackPolicy() == PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP) {
            expiry = choice.contingency() == null
                ? "gui.veiled.choice.expiry.random_or_skip" : "gui.veiled.choice.expiry.saved_random_or_skip";
        } else if (choice.contingency() != null) {
            expiry = "gui.veiled.choice.expiry.saved_then_automatic";
        } else if (choice.fallbackPolicy() == PromptTimeoutPolicies.SKIP) {
            expiry = "gui.veiled.choice.expiry.skip";
        }
        long tick = session.currentTick();
        return new ChoiceDeadlineView(tick, session.choices().responseTicksRemaining(choice.id(), tick),
            session.choices().responseClockRunning(choice.id()), expiry);
    }
}
