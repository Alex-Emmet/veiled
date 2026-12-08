package net.methanium.veiled.infrastructure.navigation.page;

import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;

import java.util.LinkedHashMap;

public final class NavigationPageCache implements AutoCloseable {
    private static final int MAX_RESIDENT_SHARDS = 256;
    private static final long MAX_RESIDENT_UNITS = 2_000_000;
    private final int residentShards;
    private final long residentUnits;
    private final LinkedHashMap<ShardedNavigationPage.Key,
        LinkedHashMap<ShardedNavigationPage.Key, NavigationPageLookup>> shards = new LinkedHashMap<>();
    private long units;

    public NavigationPageCache() { this(MAX_RESIDENT_SHARDS, MAX_RESIDENT_UNITS); }

    public NavigationPageCache(int residentShards, long residentUnits) {
        if (residentShards <= 0 || residentUnits <= 0) throw new IllegalArgumentException("Invalid navigation cache allowance");
        this.residentShards = residentShards;
        this.residentUnits = residentUnits;
    }

    public boolean contains(ShardedNavigationPage.Key key) {
        var shard = shards.get(shard(key));
        return shard != null && shard.containsKey(key);
    }

    public NavigationPageLookup acquire(ShardedNavigationPage.Key key) {
        var shardKey = shard(key);
        var shard = shards.get(shardKey);
        var result = shard == null ? null : shard.get(key);
        if (result == null) return new NavigationPageLookup.Missing(key.coordinate());

        shard.putLast(key, result);
        shards.putLast(shardKey, shard);
        if (result instanceof NavigationPageLookup.Available available)
            return new NavigationPageLookup.Available(available.lease().retain());
        return result;
    }

    public void put(ShardedNavigationPage.Key key, NavigationPageLookup lookup) {
        var shardKey = shard(key);
        var shard = shards.computeIfAbsent(shardKey, ignored -> new LinkedHashMap<>());
        shards.putLast(shardKey, shard);
        release(shard.putLast(key, lookup));
        units += units(lookup);
        while (shards.size() > residentShards || units > residentUnits) {
            if (shards.size() == 1) {
                if (shard.size() <= 1) break;
                release(shard.pollFirstEntry().getValue());
            } else {
                shards.pollFirstEntry().getValue().values().forEach(this::release);
            }
        }
    }

    public void putPrefetched(ShardedNavigationPage.Key key, NavigationPageLookup lookup) {
        var shardKey = shard(key);
        var shard = shards.get(shardKey);
        var previous = shard == null ? null : shard.get(key);
        long additionalUnits = units(lookup) - (previous == null ? 0 : units(previous));
        if (previous instanceof NavigationPageLookup.Available || previous instanceof NavigationPageLookup.Absent
                || shard == null && shards.size() >= residentShards || units + additionalUnits > residentUnits) {
            close(lookup);
            return;
        }

        if (shard == null) {
            shard = new LinkedHashMap<>();
            shards.putFirst(shardKey, shard);
        }
        release(shard.putFirst(key, lookup));
        units += units(lookup);
    }

    private static ShardedNavigationPage.Key shard(ShardedNavigationPage.Key key) {
        return ShardedNavigationPage.Key.nodes(key.coordinate(), key.shard());
    }

    private static long units(NavigationPageLookup result) {
        return result instanceof NavigationPageLookup.Available available ? Math.max(1, available.lease().units()) : 1;
    }

    private void release(NavigationPageLookup result) {
        if (result == null) return;
        units -= units(result);
        close(result);
    }

    public static void close(NavigationPageLookup result) {
        if (result instanceof NavigationPageLookup.Available available) available.lease().close();
    }

    @Override public void close() {
        shards.values().forEach(shard -> shard.values().forEach(NavigationPageCache::close));
        shards.clear();
        units = 0;
    }
}
