package net.methanium.veiled.client.hud;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.network.notice.UiNoticePriority;

/** Paused notices retain their display time. Critical events have protected retention. */
public final class UiNoticeQueue<T> {
    private final List<UiNotice<T>> pending = new ArrayList<>();
    private final int maximumPending;
    private UiNotice<T> active;

    public UiNoticeQueue() { this(8); }
    public UiNoticeQueue(int maximumPending) {
        if (maximumPending < 0) throw new IllegalArgumentException("Negative queue capacity");
        this.maximumPending = maximumPending;
    }

    public void offer(UiNotice<T> incoming) {
        for (int i = 0; i < pending.size(); i++) {
            if (!pending.get(i).key().equals(incoming.key())) continue;
            if (active != null && incoming.priority().rank() <= active.priority().rank()) {
                pending.set(i, incoming);
                enforceCapacity();
                return;
            }
            pending.remove(i);
            break;
        }
        if (active == null || active.key().equals(incoming.key())) {
            active = incoming;
        } else if (incoming.priority().rank() > active.priority().rank()) {
            pending.addFirst(active);
            active = incoming;
        } else {
            pending.add(incoming);
        }
        enforceCapacity();
    }

    public void tick() {
        if (active == null || active.remainingTicks() == 1) advance();
        else active = active.withRemaining(active.remainingTicks() - 1);
    }

    private void advance() {
        int best = -1;
        for (int i = 0; i < pending.size(); i++) {
            if (best < 0 || pending.get(i).priority().rank() > pending.get(best).priority().rank()) best = i;
        }
        active = best < 0 ? null : pending.remove(best);
    }

    public void invalidateGroup(String group) {
        removeIf(notice -> notice.group().equals(group));
    }

    public void removeIf(java.util.function.Predicate<UiNotice<T>> predicate) {
        pending.removeIf(predicate);
        if (active != null && predicate.test(active)) advance();
    }

    public T current() { return active == null ? null : active.content(); }
    public int pendingCount() { return pending.size(); }
    public void clear() { active = null; pending.clear(); }

    private void enforceCapacity() {
        while (pending.size() > maximumPending) {
            int candidate = -1;
            for (int i = 0; i < pending.size(); i++) {
                var notice = pending.get(i);
                if (notice.priority().rank() >= UiNoticePriority.PUBLIC_DECLARATION.rank()) continue;
                if (candidate < 0 || notice.priority().rank() < pending.get(candidate).priority().rank()) candidate = i;
            }
            if (candidate < 0) return;
            pending.remove(candidate);
        }
    }
}
