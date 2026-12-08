package net.methanium.veiled.spatial.navigation.page;



public enum NavigationNodeKind {
    GROUND(1), LADDER(2);

    private final int id;

    NavigationNodeKind(int id) { this.id = id; }

    public int id() { return id; }

    public static NavigationNodeKind fromId(int id) {
        return switch (id) {
            case 1 -> GROUND;
            case 2 -> LADDER;
            default -> throw new IllegalArgumentException("Unknown navigation node kind: " + id);
        };
    }
}
