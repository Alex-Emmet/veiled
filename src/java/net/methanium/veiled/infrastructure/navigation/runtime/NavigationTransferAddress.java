package net.methanium.veiled.infrastructure.navigation.runtime;

import java.util.HashSet;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetAddress;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;

public record NavigationTransferAddress(long value, ShardedNavigationPage.Key physical, RoadAssetKey road, long preloadPage,
        List<ShardedNavigationPage.Key> physicalPages, long attempt) {
    public static final int MAX_PHYSICAL_PAGES = 8;

    public NavigationTransferAddress {
        if (attempt < 0) throw new IllegalArgumentException("Invalid navigation transfer attempt");
        physicalPages = List.copyOf(physicalPages);
        if (!physicalPages.isEmpty() && (physicalPages.size() > MAX_PHYSICAL_PAGES || physical == null
                || !physical.equals(physicalPages.getFirst()) || new HashSet<>(physicalPages).size() != physicalPages.size()))
            throw new IllegalArgumentException("Invalid physical page batch address");
        physicalPages.forEach(ShardedNavigationPage.Key::requirePhysical);
        if (preloadPage < -1 || preloadPage >= 0 && (value != -1 || physical != null || road != null))
            throw new IllegalArgumentException("Inconsistent preload address");
        if (road != null) {
            if (physical != null || value != Long.MIN_VALUE) throw new IllegalArgumentException("Inconsistent road index address");
        } else if (physical != null) {
            physical.requirePhysical();
            if (value != physical.coordinate().value()) throw new IllegalArgumentException("Inconsistent sharded navigation address");
        } else if (value >= 0) new NavigationPageId(value);
        else if (value < -1) PathAssetAddress.decode(value);
    }

    public NavigationTransferAddress withAttempt(long nextAttempt) {
        return attempt == nextAttempt ? this : new NavigationTransferAddress(value, physical, road, preloadPage, physicalPages, nextAttempt);
    }

    public NavigationTransferAddress(long value, ShardedNavigationPage.Key physical, RoadAssetKey road, long preloadPage,
            List<ShardedNavigationPage.Key> physicalPages) {
        this(value, physical, road, preloadPage, physicalPages, 0);
    }

    public NavigationTransferAddress(long value, ShardedNavigationPage.Key physical, RoadAssetKey road, long preloadPage) {
        this(value, physical, road, preloadPage, List.of());
    }

    public NavigationTransferAddress(List<ShardedNavigationPage.Key> pages) {
        this(pages.getFirst().coordinate().value(), pages.getFirst(), null, -1, pages);
    }

    public NavigationTransferAddress(long value, ShardedNavigationPage.Key physical, RoadAssetKey road) {
        this(value, physical, road, -1);
    }

    public static NavigationTransferAddress preload(long page) {
        if (page < 0) throw new IllegalArgumentException("Invalid preload page");
        return new NavigationTransferAddress(-1, null, null, page);
    }

    public NavigationTransferAddress(long value) { this(value, null, null); }
    public NavigationTransferAddress(ShardedNavigationPage.Key key) { this(key.coordinate().value(), key, null); }
    public NavigationTransferAddress(RoadAssetKey road) { this(Long.MIN_VALUE, null, road); }

    public static NavigationTransferAddress authored(PathAssetKey key) {
        return key instanceof RoadAssetKey road ? new NavigationTransferAddress(road)
            : new NavigationTransferAddress(PathAssetAddress.encode(key));
    }

    public PathAssetKey authored() { return road == null ? PathAssetAddress.decode(value) : road; }
}
