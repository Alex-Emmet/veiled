package net.methanium.veiled.client.hud;

import java.util.Objects;
import net.methanium.veiled.network.notice.UiNoticePriority;

public record UiNotice<T>(String key, String group, T content, UiNoticePriority priority, long remainingTicks) {
    public UiNotice {
        Objects.requireNonNull(key);
        Objects.requireNonNull(group);
        Objects.requireNonNull(content);
        Objects.requireNonNull(priority);
        if (remainingTicks <= 0) throw new IllegalArgumentException("Notice duration must be positive");
    }

    public UiNotice<T> withRemaining(long ticks) {
        return new UiNotice<>(key, group, content, priority, ticks);
    }
}
