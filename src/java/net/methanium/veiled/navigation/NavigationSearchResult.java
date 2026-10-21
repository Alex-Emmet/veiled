package net.methanium.veiled.navigation;

public sealed interface NavigationSearchResult {
    record Found(NavigationRoute route) implements NavigationSearchResult {}
    record Unreachable() implements NavigationSearchResult {}
    record NoStartingNode() implements NavigationSearchResult {}
}
