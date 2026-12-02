package net.methanium.veiled.client.screen.widgets;

public final class VerticalScrollState {
    private int offset;

    public VerticalScrollState() {}

    public int offset() { return offset; }
    public void reset() { offset = 0; }

    public void scrollTo(int position, int contentHeight, int viewportHeight) {
        offset = position;
        clamp(contentHeight, viewportHeight);
    }

    public void clamp(int contentHeight, int viewportHeight) {
        offset = Math.clamp(offset, 0, Math.max(0, contentHeight - viewportHeight));
    }

    public boolean scroll(double amount, int contentHeight, int viewportHeight) {
        int next = Math.clamp(offset - (int) Math.signum(amount) * 24,
            0, Math.max(0, contentHeight - viewportHeight));
        if (next == offset) return false;
        offset = next;
        return true;
    }
}
