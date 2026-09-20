package net.methanium.veiled.game.ability;

public record TargetSpec(TargetInputKind kind, int minimumPlayers, int maximumPlayers,
        boolean livingOnly, boolean allowSelf) {
    public static TargetSpec none() { return new TargetSpec(TargetInputKind.NONE, 0, 0, false, false); }
    public static TargetSpec player(boolean livingOnly, boolean allowSelf) {
        return new TargetSpec(TargetInputKind.PLAYER, 1, 1, livingOnly, allowSelf);
    }
    public static TargetSpec playerList(int minimum, int maximum, boolean livingOnly, boolean allowSelf) {
        return new TargetSpec(TargetInputKind.PLAYER_LIST, minimum, maximum, livingOnly, allowSelf);
    }
    public static TargetSpec exactlyPlayers(int count, boolean livingOnly, boolean allowSelf) {
        return playerList(count, count, livingOnly, allowSelf);
    }
}
