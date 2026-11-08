package net.methanium.veiled.network.view;

public record RoomStartStatus(boolean ready, java.util.List<String> reasonKeys) {
    public RoomStartStatus { reasonKeys = java.util.List.copyOf(reasonKeys); }
}
