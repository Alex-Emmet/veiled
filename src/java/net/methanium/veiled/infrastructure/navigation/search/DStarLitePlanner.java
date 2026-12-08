package net.methanium.veiled.infrastructure.navigation.search;

import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.*;
import it.unimi.dsi.fastutil.ints.Int2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.world.phys.Vec3;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;

/** Persistent, worker-confined D* Lite search over directed navigation edges. */
public final class DStarLitePlanner {
    private static final double INF = Double.POSITIVE_INFINITY;
    private record Entry(int node, NavigationPriority key) {}

    private final PreparedNavigationGraph prepared;
    private final Int2DoubleOpenHashMap g = new Int2DoubleOpenHashMap();
    private final Int2DoubleOpenHashMap rhs = new Int2DoubleOpenHashMap();
    private final Int2ObjectOpenHashMap<Entry> pending = new Int2ObjectOpenHashMap<>();
    private final IntOpenHashSet goals = new IntOpenHashSet();
    private final PriorityQueue<Entry> open = new PriorityQueue<>(Comparator.comparing(Entry::key));
    private final NavigationEdgeCosts costs;
    private final PositionRegion target;
    private final CompiledMovementPlan boundary;
    private PrimitiveIterator.OfInt goalCandidates;
    private int start, lastStart;
    private double km;
    private boolean initialized;
    private int lastExpansions;

    public DStarLitePlanner(PreparedNavigationGraph prepared, PositionRegion target, int start,
            NavigationAccessSnapshot access) {
        this(prepared, target, start, access, null);
    }

    public DStarLitePlanner(PreparedNavigationGraph prepared, PositionRegion target, int start,
            NavigationAccessSnapshot access, CompiledMovementPlan boundary) {
        this.prepared = Objects.requireNonNull(prepared);
        this.target = Objects.requireNonNull(target);
        this.boundary = boundary;
        this.costs = new NavigationEdgeCosts(access, boundary == null || boundary.volumes().isEmpty() ? null : edge ->
            NavigationBoundaryClearance.allows(boundary, prepared.graph().nodes().get(edge.from()).position(), edge.passage()));
        g.defaultReturnValue(INF);
        rhs.defaultReturnValue(INF);
        goalCandidates = prepared.spatialIndex().goalCandidates(target);
        this.start = this.lastStart = start;
    }

    public long retainedUnits() {
        return 1L + g.size() + rhs.size() + pending.size() + goals.size() + open.size();
    }

    private int initializeGoals(int budget, Runnable checkpoint) {
        if (goalCandidates == null) return budget;
        while (budget > 0 && goalCandidates.hasNext()) {
            checkpoint.run();
            int candidate = goalCandidates.nextInt();
            Vec3 point = prepared.graph().nodes().get(candidate).position();
            if (target.target().contains(point.x, point.y, point.z)
                    && (boundary == null || boundary.contains(NavigationBoundaryClearance.body(point.x, point.z)))) {
                goals.add(candidate);
                rhs.put(candidate, 0);
                insert(candidate);
            }
            budget--;
        }
        if (!goalCandidates.hasNext()) goalCandidates = null;
        return budget;
    }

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
        return repairAndExtract(expansionBudget, NavigationDeadline.countOnly().checkpoint());
    }

    public NavigationSearchResult repairAndExtract(int expansionBudget, Runnable checkpoint) {
        var stage = initialized ? PerformanceStage.NAVIGATION_DSTAR_REPAIR : PerformanceStage.NAVIGATION_DSTAR_INITIAL;
        var counter = initialized ? PerformanceCounter.NAVIGATION_DSTAR_REPAIRS : PerformanceCounter.NAVIGATION_DSTAR_INITIAL_SEARCHES;
        PerformanceRegistry.shared.add(counter, 1);
        try (var ignored = PerformanceTimer.start(stage)) {
            int remaining = initializeGoals(Math.max(1, expansionBudget), checkpoint);
            if (goalCandidates == null && goals.isEmpty()) return new NavigationSearchResult.Unreachable();
            boolean complete = goalCandidates == null && computeShortestPath(remaining, checkpoint);
            PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_DSTAR_EXPANSIONS, lastExpansions);
            if (!complete) {
                PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_DSTAR_INCOMPLETE_TASKS, 1);
                return new NavigationSearchResult.Incomplete();
            }
            initialized = true;
            if (!Double.isFinite(g.get(start))) return new NavigationSearchResult.Unreachable();
            return new NavigationSearchResult.Found(extract(checkpoint));
        }
    }

    public NavigationRoutePlan extract() {
        return extract(NavigationDeadline.countOnly().checkpoint());
    }

    private NavigationRoutePlan extract(Runnable checkpoint) {
        var nodes = new ArrayList<Integer>();
        var edges = new ArrayList<NavigationEdge>();
        var route = new ArrayList<Vec3>();
        var segments = new ArrayList<TraversalType>();
        var seen = new IntOpenHashSet();
        int current = start;
        nodes.add(current); route.add(prepared.graph().nodes().get(current).position()); seen.add(current);
        while (!goals.contains(current)) {
            checkpoint.run();
            NavigationEdge best = null;
            double bestValue = INF;
            for (var edge : prepared.graph().adjacency().get(current)) {
                double value = costs.cost(edge) + g.get(edge.to());
                if (value < bestValue || value == bestValue && best != null && edge.to() < best.to()) {
                    bestValue = value; best = edge;
                }
            }
            if (best == null || !Double.isFinite(bestValue) || !seen.add(best.to()))
                throw new IllegalStateException("D* Lite route reconstruction failed");
            edges.add(best); nodes.add(best.to());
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
        var affected = new IntOpenHashSet();
        for (var edge : changed) affected.add(edge.from());
        affected.forEach((int node) -> {
            NavigationDeadline.countOnly().checkpoint().run();
            updateVertex(node);
        });
    }
    private boolean computeShortestPath(int budget, Runnable checkpoint) {
        int expanded = 0;
        lastExpansions = 0;
        while (topKey().compareTo(calculateKey(start)) < 0 || Double.compare(rhs.get(start), g.get(start)) != 0) {
            checkpoint.run();
            if (expanded >= budget) { lastExpansions = expanded; return false; }
            Entry entry = popValid();
            if (entry == null) throw new IllegalStateException("Inconsistent D* Lite priority queue");
            int u = entry.node();
            NavigationPriority next = calculateKey(u);
            if (entry.key().compareTo(next) < 0) insert(u);
            else if (g.get(u) > rhs.get(u)) {
                g.put(u, rhs.get(u));
                prepared.reverseIndex().forEachPredecessor(u, this::updateVertex);
            } else {
                g.remove(u); updateVertex(u);
                prepared.reverseIndex().forEachPredecessor(u, this::updateVertex);
            }
            expanded++;
        }
        lastExpansions = expanded;
        return true;
    }
    private void updateVertex(int u) {
        if (!goals.contains(u)) {
            double best = INF;
            for (var edge : prepared.graph().adjacency().get(u)) best = Math.min(best, costs.cost(edge) + g.get(edge.to()));
            if (Double.isFinite(best)) rhs.put(u, best);
            else rhs.remove(u);
        }
        pending.remove(u);
        if (Double.compare(g.get(u), rhs.get(u)) != 0) insert(u);
    }
    private void insert(int node) {
        var entry = new Entry(node, calculateKey(node));
        pending.put(node, entry);
        open.add(entry);
    }
    private Entry popValid() {
        discardStale();
        if (open.isEmpty()) return null;
        Entry entry = open.remove();
        pending.remove(entry.node());
        return entry;
    }
    private NavigationPriority topKey() { discardStale(); return open.isEmpty() ? new NavigationPriority(INF, INF) : open.peek().key(); }
    private void discardStale() {
        while (!open.isEmpty() && open.peek() != pending.get(open.peek().node())) open.remove();
    }
    private NavigationPriority calculateKey(int node) {
        double best = Math.min(g.get(node), rhs.get(node));
        return new NavigationPriority(best + heuristic(start, node) + km, best);
    }
    private double heuristic(int a, int b) {
        return prepared.graph().nodes().get(a).position().distanceTo(prepared.graph().nodes().get(b).position());
    }
}
