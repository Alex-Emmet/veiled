package net.methanium.veiled.map.authoring.target;

public enum EditorTargetKind {
    DAY_SPAWN(false),
    MEETING_AREA(false),
    HOUSE(true),
    SEAT(true),
    EXECUTION(true);

    private final boolean indexed;

    EditorTargetKind(boolean indexed) {
        this.indexed = indexed;
    }

    public boolean indexed() {
        return indexed;
    }
}
