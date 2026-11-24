package net.methanium.veiled.game.mechanics.choice;

import java.util.Objects;
import net.methanium.veiled.game.session.random.TickMath;

final class ChoiceResponseWindow {
    private ChoiceInputClose close;
    private Long suspendedAt;

    ChoiceResponseWindow(ChoiceInputClose close) {
        this.close = Objects.requireNonNull(close);
    }

    ChoiceInputClose close() { return close; }
    boolean suspended() { return suspendedAt != null; }

    boolean openAt(long tick) {
        if (!(close instanceof ChoiceInputClose.WhenOpened pending)) return false;
        close = new ChoiceInputClose.AtDeadline(pending.window(), TickMath.deadline(tick, pending.durationTicks()));
        return true;
    }

    boolean synchronize(boolean unavailable, long tick) {
        if (!(close instanceof ChoiceInputClose.AtDeadline deadline)) return false;
        if (unavailable) {
            if (suspendedAt != null) return false;
            suspendedAt = tick;
            return true;
        }
        if (suspendedAt == null) return false;
        long elapsed = Math.subtractExact(tick, suspendedAt);
        if (elapsed < 0) throw new IllegalArgumentException("Clock moved backwards");
        close = new ChoiceInputClose.AtDeadline(deadline.window(), TickMath.deadline(deadline.tick(), elapsed));
        suspendedAt = null;
        return true;
    }

    long remainingAt(long tick) {
        if (!(close instanceof ChoiceInputClose.AtDeadline deadline))
            throw new IllegalStateException("Response window has not opened");
        long sample = suspendedAt == null ? tick : suspendedAt;
        return sample >= deadline.tick() ? 0 : Math.subtractExact(deadline.tick(), sample);
    }
}
