package net.methanium.veiled.navigation;

public sealed interface NavigationSearchResult {
    record Found(NavigationRoutePlan plan) implements NavigationSearchResult {
        public Found(NavigationRoute route) {
            this(new NavigationRoutePlan(java.util.List.of(), java.util.List.of(), route, route));
        }
        public NavigationRoute route() { return plan.displayRoute(); }
    }
    record Unreachable() implements NavigationSearchResult {}
    record NoStartingNode() implements NavigationSearchResult {}
    record Incomplete() implements NavigationSearchResult {}
}
