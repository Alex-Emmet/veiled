package net.methanium.veiled.map;

public record EditorMarker(String kind, int index) {
    public EditorMarker {
        if (!java.util.Set.of("day", "meeting", "house", "seat", "execution").contains(kind)) throw new IllegalArgumentException("Unknown marker kind: " + kind);
        if (index < 0) throw new IllegalArgumentException("Marker index must be nonnegative");
    }

    public PositionRegion get(MapDraft draft) {
        return switch (kind) {
            case "day" -> draft.daySpawn();
            case "meeting" -> draft.meetingArea();
            case "house" -> draft.playerSlots().get(index).house();
            case "seat" -> draft.playerSlots().get(index).meetingSeat();
            default -> draft.executionPositions().get(index);
        };
    }

    public void set(MapDraft draft, PositionRegion region) {
        switch (kind) {
            case "day" -> draft.setDaySpawn(region);
            case "meeting" -> draft.setMeetingArea(region);
            case "house" -> draft.setSlotHouse(index, region);
            case "seat" -> draft.setSlotMeetingSeat(index, region);
            default -> draft.setExecutionPosition(index, region);
        }
    }

    public String path() {
        return switch (kind) {
            case "day" -> "daySpawn";
            case "meeting" -> "meetingArea";
            case "house" -> "playerSlots[" + index + "].house";
            case "seat" -> "playerSlots[" + index + "].meetingSeat";
            default -> "executionPositions[" + index + "]";
        };
    }

    public static java.util.List<EditorMarker> all(MapDraft draft) {
        var markers = new java.util.ArrayList<EditorMarker>();
        markers.add(new EditorMarker("day", 0));
        markers.add(new EditorMarker("meeting", 0));
        for (int i = 0; i < draft.playerSlots().size(); i++) {
            markers.add(new EditorMarker("house", i));
            markers.add(new EditorMarker("seat", i));
        }
        for (int i = 0; i < draft.executionPositions().size(); i++) markers.add(new EditorMarker("execution", i));
        return java.util.List.copyOf(markers);
    }
}
