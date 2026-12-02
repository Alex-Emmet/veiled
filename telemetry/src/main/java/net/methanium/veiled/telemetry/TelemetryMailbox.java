package net.methanium.veiled.telemetry;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

final class TelemetryMailbox {
    record Entry(TelemetryRecord record, TelemetryRuntime.PersistenceReceipt receipt) {
        void complete(boolean confirmed) { if (receipt != null) receipt.completion().complete(confirmed); }
    }
    record Admission(boolean accepted, Entry displaced) { }

    private final int capacity;
    private final ArrayDeque<Entry> errors = new ArrayDeque<>(), routine = new ArrayDeque<>();
    private Entry terminal;
    private boolean terminalAdmitted;
    private boolean accepting = true;

    TelemetryMailbox(int capacity) { this.capacity = capacity; }

    synchronized Admission offer(Entry entry) {
        if (!accepting) return new Admission(false, null);
        var priority = entry.record().priority();
        if (priority == DeliveryPriority.TERMINAL) {
            if (terminalAdmitted) return new Admission(false, null);
            terminalAdmitted = true;
            terminal = entry;
            notifyAll();
            return new Admission(true, null);
        }
        Entry displaced = null;
        if (errors.size() + routine.size() >= capacity) {
            if (priority != DeliveryPriority.ERROR || routine.isEmpty()) return new Admission(false, null);
            displaced = routine.removeFirst();
        }
        (priority == DeliveryPriority.ERROR ? errors : routine).addLast(entry);
        notifyAll();
        return new Admission(true, displaced);
    }

    synchronized Entry pollHighPriority() {
        if (terminal == null) return errors.pollFirst();
        Entry entry = terminal;
        terminal = null;
        return entry;
    }

    synchronized Entry pollRoutine() { return routine.pollFirst(); }

    synchronized Entry poll(long waitMillis) throws InterruptedException {
        if (waitMillis > 0 && accepting && empty()) TimeUnit.MILLISECONDS.timedWait(this, waitMillis);
        Entry priority = pollHighPriority();
        return priority == null ? pollRoutine() : priority;
    }

    synchronized boolean accepting() { return accepting; }
    synchronized boolean empty() { return terminal == null && errors.isEmpty() && routine.isEmpty(); }

    synchronized void seal() {
        accepting = false;
        notifyAll();
    }

    synchronized List<Entry> discard() {
        seal();
        var discarded = new ArrayList<Entry>();
        Entry next;
        while ((next = pollHighPriority()) != null) discarded.add(next);
        discarded.addAll(routine);
        routine.clear();
        return discarded;
    }
}
