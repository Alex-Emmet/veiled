package net.methanium.veiled.client.screen.book.render;

import net.methanium.veiled.client.screen.*;

enum RoleBookPatch {
    UPPER_LEFT_CORNER(0, 0),
    UPPER_BORDER(16, 0),
    UPPER_CENTER(32, 0),
    LEFT_BORDER(0, 16),
    PAGE(16, 16),
    CENTER_BORDER(32, 16),
    LEFT_BORDER_CENTER(0, 32),
    RIGHT_BORDER_CENTER(16, 32),
    CENTER_ELEMENT(32, 32);

    private final int u;
    private final int v;

    RoleBookPatch(int u, int v) {
        this.u = u;
        this.v = v;
    }

    int u() { return u; }
    int v() { return v; }
}
