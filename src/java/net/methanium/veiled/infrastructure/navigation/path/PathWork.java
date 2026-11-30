package net.methanium.veiled.infrastructure.navigation.path;

import net.methanium.veiled.infrastructure.navigation.search.NavigationDeadline;

final class PathWork {
    private int remaining;
    private final NavigationDeadline deadline;
    private final PathWork parent;

    PathWork(int budget) {
        this(budget, NavigationDeadline.countOnly());
    }

    PathWork(int budget, NavigationDeadline deadline) {
        this(budget, deadline, null);
    }

    private PathWork(int budget, NavigationDeadline deadline, PathWork parent) {
        this.deadline = deadline;
        this.parent = parent;
        if (budget <= 0) throw new IllegalArgumentException("Non-positive path work budget");
        remaining = budget;
    }

    boolean available() { return remaining > 0 && hasTime(); }
    boolean hasTime() { return deadline.canStartStep(); }
    Runnable checkpoint() { return deadline.checkpoint(); }
    PathWork slice(int budget) { return new PathWork(budget, deadline, this); }
    int remaining() { return remaining; }

    void spend(int work) {
        if (work < 0 || work > remaining) throw new IllegalArgumentException("Invalid path work amount");
        remaining -= work;
        if (parent == null) deadline.recordWork(work);
        else parent.spend(work);
    }

    boolean take() {
        if (!available()) return false;
        spend(1);
        return true;
    }
}
