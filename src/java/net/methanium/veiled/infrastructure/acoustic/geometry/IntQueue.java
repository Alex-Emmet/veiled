package net.methanium.veiled.infrastructure.acoustic.geometry;

final class IntQueue {
    private int[] values = new int[64];
    private int head;
    private int size;

    boolean isEmpty() { return size == 0; }

    void add(int value) {
        if (size == values.length) {
            int[] grown = new int[Math.multiplyExact(values.length, 2)];
            for (int index = 0; index < size; index++) grown[index] = values[(head + index) % values.length];
            values = grown;
            head = 0;
        }
        values[(head + size++) % values.length] = value;
    }

    int remove() {
        if (isEmpty()) throw new java.util.NoSuchElementException();
        int value = values[head];
        head = (head + 1) % values.length;
        size--;
        return value;
    }
}
