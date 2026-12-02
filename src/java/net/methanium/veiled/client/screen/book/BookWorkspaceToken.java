package net.methanium.veiled.client.screen.book;

public final class BookWorkspaceToken {
    public BookWorkspaceToken() {}

    public static BookWorkspaceToken of(net.minecraft.client.gui.screens.Screen screen) {
        var visited = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<net.minecraft.client.gui.screens.Screen, Boolean>());
        while (screen != null && visited.add(screen)) {
            if (screen instanceof BookWorkspaceSurface surface) return surface.bookWorkspaceToken();
            if (screen instanceof net.methanium.veiled.client.screen.VeiledSubScreen child) screen = child.backScreen();
            else return null;
        }
        return null;
    }
}
