package net.methanium.veiled.infrastructure.navigation.runtime;

import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetAddress;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;

public record NavigationTransferAddress(long value, ShardedNavigationPage.Key physical, RoadAssetKey road) {
    public NavigationTransferAddress {
        if (road != null) {
            if (physical != null || value != Long.MIN_VALUE) throw new IllegalArgumentException("Inconsistent road index address");
        } else if (physical != null) {
            physical.requirePhysical();
            if (value != physical.coordinate().value()) throw new IllegalArgumentException("Inconsistent sharded navigation address");
        } else if (value >= 0) new NavigationPageId(value);
        else if (value < -1) PathAssetAddress.decode(value);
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
