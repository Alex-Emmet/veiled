package net.methanium.veiled.position.boundary;

public enum BoundaryReason {
    MAP(0), MEETING(1), SEAT(2), EXECUTION(3);

    private final int wireTag;
    BoundaryReason(int wireTag) { this.wireTag = wireTag; }
    public int wireTag() { return wireTag; }

    public static BoundaryReason fromWire(int tag) {
        return switch (tag) {
            case 0 -> MAP;
            case 1 -> MEETING;
            case 2 -> SEAT;
            case 3 -> EXECUTION;
            default -> throw new IllegalArgumentException("Unknown boundary reason");
        };
    }
}
