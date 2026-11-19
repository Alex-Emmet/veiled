package net.methanium.veiled.debug.performance;

final class CounterWindow {
    private long value;
    synchronized void add(long amount) { if (amount >= 0) value += amount; }
    synchronized long drain() { long result = value; value = 0; return result; }
}
