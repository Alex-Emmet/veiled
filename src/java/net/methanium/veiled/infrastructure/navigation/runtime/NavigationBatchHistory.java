package net.methanium.veiled.infrastructure.navigation.runtime;

import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage.Key;

public final class NavigationBatchHistory {
    private static final int MAX_SHARDS = 32;
    private final LinkedHashMap<Key, BitSet> outgoing = new LinkedHashMap<>(16, .75f, true);

    public BitSet snapshot(Key key) {
        if (key == null) return new BitSet();
        var sent = outgoing.get(Key.nodes(key.coordinate(), key.shard()));
        return sent == null ? new BitSet() : (BitSet) sent.clone();
    }

    public void sent(List<Key> included) {
        for (var key : included) {
            if (key.kind() != ShardedNavigationPage.Kind.OUTGOING || key.firstOrdinal() != 0) continue;
            var shard = Key.nodes(key.coordinate(), key.shard());
            outgoing.computeIfAbsent(shard, ignored -> new BitSet()).set(key.localNode());
        }
        while (outgoing.size() > MAX_SHARDS) outgoing.pollFirstEntry();
    }
}
