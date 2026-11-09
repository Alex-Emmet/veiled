package net.methanium.veiled.debug.client;

import java.util.ArrayDeque;
import java.util.List;

/** Each consent observation owns its own bounded, detached transition history. */
public final class UiHistory {
    public static final int CAPACITY = 64;
    private final ArrayDeque<UiMark> marks = new ArrayDeque<>();

    public synchronized void add(UiMark mark) {
        if (marks.size() == CAPACITY) marks.removeFirst();
        marks.addLast(mark);
    }

    public synchronized List<UiMark> snapshot() { return List.copyOf(marks); }
}
