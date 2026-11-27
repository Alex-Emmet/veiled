package net.methanium.veiled.infrastructure.navigation.search;

public sealed interface PagedRouteResult {
    record Ready(RouteWindow window) implements PagedRouteResult {}
    record Searching(NavigationSearchResult state) implements PagedRouteResult {
        public Searching {
            if (state instanceof NavigationSearchResult.Found)
                throw new IllegalArgumentException("Paged routes require a route window");
        }
    }
}
