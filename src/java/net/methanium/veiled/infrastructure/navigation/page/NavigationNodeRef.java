package net.methanium.veiled.infrastructure.navigation.page;

import java.util.Objects;

public record NavigationNodeRef(NavigationPageId page, int localId) {
    public NavigationNodeRef {
        Objects.requireNonNull(page);
        if (localId < 0 || localId >= NavigationPage.MAX_NODES)
            throw new IllegalArgumentException("Navigation page local ID out of range");
    }
}
