package net.methanium.veiled.client.session;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.config.model.VeiledTicks;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.network.view.gameplay.participant.ChoiceDeadlineView;
import net.methanium.veiled.network.view.gameplay.participant.ChoiceProgressView;
import net.methanium.veiled.network.view.gameplay.participant.ChoiceViewState;
import net.methanium.veiled.network.view.gameplay.participant.PendingPromptView;
import org.junit.jupiter.api.Test;

final class PromptCountdownStateTest {
    private final PromptCountdownState clocks = new PromptCountdownState();
    private final UUID match = UUID.randomUUID();
    private final UUID viewer = UUID.randomUUID();
    private final UUID promptId = UUID.randomUUID();

    @Test void publicClockAndPauseUpdatesPreserveElapsedTimeEvenWithAnOlderPrivateSample() {
        long duration = VeiledTicks.seconds(10);
        long elapsed = VeiledTicks.seconds(3);
        long resumedAt = elapsed + VeiledTicks.seconds(8);
        var original = prompt(1, duration, true);
        clocks.accept(match, viewer, List.of(original), false, 0);
        clocks.accept(match, viewer, List.of(original), false, VeiledTicks.SECOND);
        assertEquals(duration - elapsed, clocks.remaining(promptId, elapsed));

        var older = prompt(0, duration + elapsed, true);
        clocks.accept(match, viewer, List.of(older), true, elapsed);
        assertEquals(duration - elapsed, clocks.remaining(promptId, resumedAt));

        clocks.accept(match, viewer, List.of(original), false, resumedAt);
        assertEquals(duration - elapsed - VeiledTicks.SECOND, clocks.remaining(promptId, resumedAt + VeiledTicks.SECOND));
    }

    @Test void sameTickAdmissionChangeUsesTheAuthoritativeRemainder() {
        clocks.accept(match, viewer, List.of(prompt(10, 50, true)), false, 0);
        clocks.accept(match, viewer, List.of(prompt(10, 45, false)), false, 10);
        assertEquals(45, clocks.remaining(promptId, 15));

        clocks.accept(match, viewer, List.of(prompt(11, 45, true)), false, 15);
        assertEquals(40, clocks.remaining(promptId, 20));
        clocks.accept(match, viewer, List.of(), false, 21);
        assertEquals(-1, clocks.remaining(promptId, 21));
    }

    @Test void differentViewerCannotInheritTheCountdown() {
        var prompt = prompt(10, 50, true);
        clocks.accept(match, viewer, List.of(prompt), false, 0);
        clocks.accept(match, UUID.randomUUID(), List.of(prompt), false, 0);
        assertEquals(-1, clocks.remaining(promptId, 0));
    }

    private PendingPromptView prompt(long tick, long remaining, boolean running) {
        var deadline = new ChoiceDeadlineView(tick, remaining, running, "gui.veiled.choice.expiry.random_or_skip");
        return new PendingPromptView(promptId, viewer, "test", "test.name", "test.description", "test", TargetSpec.none(),
            PromptVisibility.PRIVATE, ChoiceRequirement.REQUIRED, tick + remaining, running, Set.of(),
            new ChoiceProgressView(ChoiceViewState.AWAITING_INPUT, null, "gui.veiled.choice.in_current_cascade", deadline));
    }
}
