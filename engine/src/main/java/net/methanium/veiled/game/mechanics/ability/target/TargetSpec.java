package net.methanium.veiled.game.mechanics.ability.target;

import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

public record TargetSpec(TargetInputKind kind, int minimumPlayers, int maximumPlayers,
        TargetLifeRequirement life, boolean allowSelf, TargetLifeView lifeView, java.util.List<TargetExclusion> exclusions,
        Set<String> allowedRoleIds) {
    public TargetSpec {
        java.util.Objects.requireNonNull(kind);
        java.util.Objects.requireNonNull(life);
        java.util.Objects.requireNonNull(lifeView);
        exclusions = java.util.List.copyOf(exclusions);
        if (allowedRoleIds != null) allowedRoleIds = Set.copyOf(allowedRoleIds);
        if (minimumPlayers < 0 || maximumPlayers < minimumPlayers) {
            throw new IllegalArgumentException("Invalid target player limits");
        }
    }
    public TargetSpec(TargetInputKind kind, int minimumPlayers, int maximumPlayers,
            TargetLifeRequirement life, boolean allowSelf, TargetLifeView lifeView, java.util.List<TargetExclusion> exclusions) {
        this(kind, minimumPlayers, maximumPlayers, life, allowSelf, lifeView, exclusions, null);
    }
    public TargetSpec withAllowedRoles(Set<String> roles) {
        return new TargetSpec(kind, minimumPlayers, maximumPlayers, life, allowSelf, lifeView, exclusions, roles);
    }
    public TargetSpec(TargetInputKind kind, int minimumPlayers, int maximumPlayers,
            TargetLifeRequirement life, boolean allowSelf, TargetLifeView lifeView, Set<UUID> excludedPlayers) {
        this(kind, minimumPlayers, maximumPlayers, life, allowSelf, lifeView,
            excludedPlayers.stream().sorted().map(id -> new TargetExclusion(id, "tooltip.veiled.target.excluded")).toList());
    }
    public Set<UUID> excludedPlayers() {
        return exclusions.stream().map(TargetExclusion::player).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
    public ExactWork<Set<UUID>> beginExcludedPlayers() {
        var players = new TreeSet<UUID>();
        return ExactWork.forEach(exclusions, exclusion -> players.add(exclusion.player()))
            .map(ignored -> java.util.Collections.unmodifiableSet(players));
    }
    public TargetSpec withExclusions(java.util.List<TargetExclusion> exclusions) {
        return new TargetSpec(kind, minimumPlayers, maximumPlayers, life, allowSelf, lifeView, exclusions, allowedRoleIds);
    }
    public TargetSpec(TargetInputKind kind, int minimumPlayers, int maximumPlayers,
            boolean livingOnly, boolean allowSelf, TargetLifeView lifeView) {
        this(kind, minimumPlayers, maximumPlayers, livingOnly ? TargetLifeRequirement.LIVING : TargetLifeRequirement.ANY,
            allowSelf, lifeView, Set.of());
    }
    public TargetSpec(TargetInputKind kind, int minimumPlayers, int maximumPlayers,
            boolean livingOnly, boolean allowSelf) {
        this(kind, minimumPlayers, maximumPlayers, livingOnly, allowSelf, TargetLifeView.AUTHORITATIVE);
    }
    public static TargetSpec none() { return new TargetSpec(TargetInputKind.NONE, 0, 0, false, false); }
    public static TargetSpec player(boolean livingOnly, boolean allowSelf) {
        return new TargetSpec(TargetInputKind.PLAYER, 1, 1, livingOnly, allowSelf);
    }
    public static TargetSpec player(TargetLifeRequirement life, boolean allowSelf) {
        return new TargetSpec(TargetInputKind.PLAYER, 1, 1, life, allowSelf, TargetLifeView.AUTHORITATIVE, Set.of());
    }
    public static TargetSpec playerList(int minimum, int maximum, TargetLifeRequirement life, boolean allowSelf) {
        return new TargetSpec(TargetInputKind.PLAYER_LIST, minimum, maximum, life, allowSelf,
            TargetLifeView.AUTHORITATIVE, Set.of());
    }
    public TargetSpec withExcludedPlayers(Set<UUID> players) {
        return new TargetSpec(kind, minimumPlayers, maximumPlayers, life, allowSelf, lifeView,
            players.stream().sorted().map(id -> new TargetExclusion(id, "tooltip.veiled.target.excluded")).toList(), allowedRoleIds);
    }
    public TargetSpec withLifeView(TargetLifeView view) {
        return new TargetSpec(kind, minimumPlayers, maximumPlayers, life, allowSelf, view, exclusions, allowedRoleIds);
    }
    public static TargetSpec publicPlayer(boolean livingOnly, boolean allowSelf) {
        return new TargetSpec(TargetInputKind.PLAYER, 1, 1, livingOnly, allowSelf, TargetLifeView.PUBLIC);
    }
    public static TargetSpec playerList(int minimum, int maximum, boolean livingOnly, boolean allowSelf) {
        return new TargetSpec(TargetInputKind.PLAYER_LIST, minimum, maximum, livingOnly, allowSelf);
    }
    public static TargetSpec publicPlayerList(int minimum, int maximum, boolean livingOnly, boolean allowSelf) {
        return new TargetSpec(TargetInputKind.PLAYER_LIST, minimum, maximum, livingOnly, allowSelf, TargetLifeView.PUBLIC);
    }
    public static TargetSpec exactlyPlayers(int count, boolean livingOnly, boolean allowSelf) {
        return playerList(count, count, livingOnly, allowSelf);
    }
    public static TargetSpec exactlyPlayers(int count, TargetLifeRequirement life, boolean allowSelf) {
        return playerList(count, count, life, allowSelf);
    }
    public static TargetSpec publicPlayer(TargetLifeRequirement life, boolean allowSelf) {
        return player(life, allowSelf).withLifeView(TargetLifeView.PUBLIC);
    }
}
