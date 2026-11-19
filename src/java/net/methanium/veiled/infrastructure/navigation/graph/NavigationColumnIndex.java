package net.methanium.veiled.infrastructure.navigation.graph;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.Arrays;

/** Worker-owned candidates. Sorted traversal preserves deterministic node identities. */
public final class NavigationColumnIndex {
    private final Long2ObjectOpenHashMap<DoubleArrayList> heights = new Long2ObjectOpenHashMap<>();

    public void add(double x, double z, double y) {
        var values = heights.computeIfAbsent(NavigationSampling.columnKey(x, z), ignored -> new DoubleArrayList());
        // Most columns have very few surfaces. Deduplicate before retaining repeated block faces.
        for (int i = 0; i < values.size(); i++) if (Math.abs(values.getDouble(i) - y) < 0.00001) return;
        values.add(y);
    }

    public long[] keys() {
        long[] keys = heights.keySet().toLongArray();
        Arrays.sort(keys);
        return keys;
    }

    public double[] heights(long key) {
        double[] result = heights.get(key).toDoubleArray();
        Arrays.sort(result);
        return result;
    }

    public int size() { return heights.size(); }
}
