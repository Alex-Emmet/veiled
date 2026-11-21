package net.methanium.veiled.infrastructure.navigation.search;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.*;
import java.util.concurrent.CancellationException;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.world.phys.Vec3;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;

/** Persistent, worker-confined D* Lite search over directed navigation edges. */
public final class DStarLitePlanner {
    private static final double INF = Double.POSITIVE_INFINITY;
    private record Key(double first, double second) implements Comparable<Key> {
        @Override public int compareTo(Key other) {
            int firstOrder = Double.compare(first, other.first);
            return firstOrder != 0 ? firstOrder : Double.compare(second, other.second);
        }
    }
    private record Entry(int node, Key key, int version) {}

    private final PreparedNavigationGraph prepared;
    private final double[] g, rhs;
    private final int[] versions;
    private final BitSet goals = new BitSet();
    private final PriorityQueue<Entry> open = new PriorityQueue<>(Comparator.comparing(Entry::key));
    private final NavigationEdgeCosts costs;
    private int start, lastStart;
    private double km;
    private boolean initialized;
    private int lastExpansions;

    public DStarLitePlanner(PreparedNavigationGraph prepared, PositionRegion target, int start,
            NavigationAccessSnapshot access) {
        this(prepared, target, start, access, null);
    }

    public DStarLitePlanner(PreparedNavigationGraph prepared, PositionRegion target, int start,
            NavigationAccessSnapshot access, net.methanium.veiled.position.boundary.CompiledMovementPlan boundary) {
        this.prepared = Objects.requireNonNull(prepared);
        this.costs = new NavigationEdgeCosts(access, boundary == null || boundary.volumes().isEmpty() ? null : edge ->
            NavigationBoundaryClearance.allows(boundary, prepared.graph().nodes().get(edge.from()).position(), edge.passage()));
        int size = prepared.graph().nodes().size();
        g = new double[size]; rhs = new double[size]; versions = new int[size];
        Arrays.fill(g, INF); Arrays.fill(rhs, INF);
        for (var node : prepared.graph().nodes()) {
            Vec3 p = node.position();
            if (target.target().contains(p.x, p.y, p.z)
                    && (boundary == null || boundary.contains(NavigationBoundaryClearance.body(p.x, p.z)))) goals.set(node.id());
        }
        this.start = this.lastStart = start;
        for (int goal = goals.nextSetBit(0); goal >= 0; goal = goals.nextSetBit(goal + 1)) {
            rhs[goal] = 0;
            insert(goal);
        }
    }

    public boolean hasGoals() { return !goals.isEmpty(); }
    public void moveStart(int next) {
        if (next == start) return;
        km += heuristic(lastStart, next);
        start = lastStart = next;
    }
    public void access(NavigationAccessSnapshot next, Collection<NavigationEdge> changed) {
        costs.access(next);
        updateChanged(changed);
    }
    public void obstruction(NavigationEdge edge, boolean blocked) {
        costs.obstruction(edge, blocked);
        updateVertex(edge.from());
    }

    public NavigationSearchResult repairAndExtract(int expansionBudget) {
        var stage = initialized ? PerformanceStage.NAVIGATION_DSTAR_REPAIR : PerformanceStage.NAVIGATION_DSTAR_INITIAL;
        var counter = initialized ? PerformanceCounter.NAVIGATION_DSTAR_REPAIRS : PerformanceCounter.NAVIGATION_DSTAR_INITIAL_SEARCHES;
        PerformanceRegistry.shared.add(counter, 1);
        try (var ignored = PerformanceTimer.start(stage)) {
            if (!hasGoals()) return new NavigationSearchResult.Unreachable();
            boolean complete = computeShortestPath(Math.max(1, expansionBudget));
            PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_DSTAR_EXPANSIONS, lastExpansions);
            if (!complete) {
                PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_DSTAR_INCOMPLETE_TASKS, 1);
                return new NavigationSearchResult.Incomplete();
            }
            initialized = true;
            if (!Double.isFinite(g[start])) return new NavigationSearchResult.Unreachable();
            return new NavigationSearchResult.Found(extract());
        }
    }

    public NavigationRoutePlan extract() {
        var nodes = new ArrayList<Integer>();
        var edges = new ArrayList<NavigationEdge>();
        var route = new ArrayList<Vec3>();
        var segments = new ArrayList<TraversalType>();
        BitSet seen = new BitSet(g.length);
        int current = start;
        nodes.add(current); route.add(prepared.graph().nodes().get(current).position()); seen.set(current);
        while (!goals.get(current)) {
            NavigationEdge best = null;
            double bestValue = INF;
            for (var edge : prepared.graph().adjacency().get(current)) {
                double value = costs.cost(edge) + g[edge.to()];
                if (value < bestValue || value == bestValue && best != null && edge.to() < best.to()) {
                    bestValue = value; best = edge;
                }
            }
            if (best == null || !Double.isFinite(bestValue) || seen.get(best.to()))
                throw new IllegalStateException("D* Lite route reconstruction failed");
            edges.add(best); nodes.add(best.to()); seen.set(best.to());
            for (var waypoint : best.passage()) {
                route.add(waypoint);
                segments.add(best.traversal());
            }
            if (route.size() > NavigationRoute.MAX_WAYPOINTS)
                throw new IllegalStateException("Navigation route exceeds waypoint limit");
            current = best.to();
        }
        NavigationRoute raw = new NavigationRoute(route, segments);
        return new NavigationRoutePlan(nodes, edges, raw, raw);
    }

    private void updateChanged(Collection<NavigationEdge> changed) {
        BitSet affected = new BitSet(g.length);
        for (var edge : changed) affected.set(edge.from());
        for (int node = affected.nextSetBit(0); node >= 0; node = affected.nextSetBit(node + 1)) updateVertex(node);
    }
    private boolean computeShortestPath(int budget) {
        int expanded = 0;
        lastExpansions = 0;
        while (topKey().compareTo(calculateKey(start)) < 0 || Double.compare(rhs[start], g[start]) != 0) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            if (expanded >= budget) { lastExpansions = expanded; return false; }
            Entry entry = popValid();
            if (entry == null) throw new IllegalStateException("Inconsistent D* Lite priority queue");
            int u = entry.node();
            Key next = calculateKey(u);
            if (entry.key().compareTo(next) < 0) insert(u);
            else if (g[u] > rhs[u]) {
                g[u] = rhs[u];
                prepared.reverseIndex().forEachPredecessor(u, this::updateVertex);
            } else {
                g[u] = INF; updateVertex(u);
                prepared.reverseIndex().forEachPredecessor(u, this::updateVertex);
            }
            expanded++;
        }
        lastExpansions = expanded;
        return true;
    }
    private void updateVertex(int u) {
        if (!goals.get(u)) {
            double best = INF;
            for (var edge : prepared.graph().adjacency().get(u)) best = Math.min(best, costs.cost(edge) + g[edge.to()]);
            rhs[u] = best;
        }
        versions[u]++;
        if (Double.compare(g[u], rhs[u]) != 0) insert(u);
    }
    private void insert(int node) {
        int version = ++versions[node];
        open.add(new Entry(node, calculateKey(node), version));
    }
    private Entry popValid() {
        discardStale();
        if (open.isEmpty()) return null;
        Entry entry = open.remove();
        versions[entry.node()]++;
        return entry;
    }
    private Key topKey() { discardStale(); return open.isEmpty() ? new Key(INF, INF) : open.peek().key(); }
    private void discardStale() {
        while (!open.isEmpty() && open.peek().version() != versions[open.peek().node()]) open.remove();
    }
    private Key calculateKey(int node) {
        double best = Math.min(g[node], rhs[node]);
        return new Key(best + heuristic(start, node) + km, best);
    }
    private double heuristic(int a, int b) {
        return prepared.graph().nodes().get(a).position().distanceTo(prepared.graph().nodes().get(b).position());
    }
}
