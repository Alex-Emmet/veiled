package net.methanium.veiled.client.editor.navigation;

final class OwnedPress {
    private boolean down;
    private boolean ownedUntilRelease;

    void adopt(boolean currentlyDown) {
        down = currentlyDown;
        ownedUntilRelease = currentlyDown;
    }

    boolean press(boolean active) {
        if (down) return false;
        down = true;
        ownedUntilRelease = active;
        return active;
    }

    void release() {
        down = false;
        ownedUntilRelease = false;
    }

    boolean suppress(boolean active) {
        return active || ownedUntilRelease;
    }
}
