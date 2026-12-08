package net.methanium.veiled.infrastructure.navigation.page;

import net.methanium.veiled.spatial.navigation.page.NavigationPageId;

public sealed interface NavigationPageLookup {
    record Available(NavigationPageLease lease) implements NavigationPageLookup {}
    record Absent(NavigationPageId successor) implements NavigationPageLookup {}
    record Missing(NavigationPageId page) implements NavigationPageLookup {}
    record Failed(NavigationPageId page, Throwable failure) implements NavigationPageLookup {}
}
