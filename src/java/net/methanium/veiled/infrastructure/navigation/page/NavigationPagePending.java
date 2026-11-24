package net.methanium.veiled.infrastructure.navigation.page;

public final class NavigationPagePending extends RuntimeException {
    private final ShardedNavigationPage.Key key;

    NavigationPagePending(ShardedNavigationPage.Key key) {
        super("Navigation page pending", null, false, false);
        this.key = key;
    }

    public ShardedNavigationPage.Key key() { return key; }
}
