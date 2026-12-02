package net.methanium.veiled.infrastructure.navigation.graph;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.function.IntConsumer;

/** Compact incoming-edge index. Predecessors are search relationships, not reverse movement edges. */
public record NavigationReverseIndex(int[] offsets, int[] predecessors) {
    public static NavigationReverseIndex build(NavigationGraph graph) {
        return build(graph, () -> {});
    }

    static NavigationReverseIndex build(NavigationGraph graph, Runnable checkpoint) {
        int[] offsets = new int[graph.nodes().size() + 1];
        for (int from = 0; from < graph.adjacency().size(); from++) {
            NavigationGraphValidator.checkInterrupted(from, checkpoint);
            for (var edge : graph.adjacency().get(from)) offsets[edge.to() + 1]++;
        }
        for (int i = 1; i < offsets.length; i++) {
            NavigationGraphValidator.checkInterrupted(i, checkpoint);
            offsets[i] += offsets[i - 1];
        }
        int[] predecessors = new int[offsets[offsets.length - 1]];
        int[] cursor = offsets.clone();
        for (int from = 0; from < graph.adjacency().size(); from++) {
            NavigationGraphValidator.checkInterrupted(from, checkpoint);
            for (var edge : graph.adjacency().get(from)) predecessors[cursor[edge.to()]++] = from;
        }
        return new NavigationReverseIndex(offsets, predecessors);
    }

    public void forEachPredecessor(int node, IntConsumer action) {
        for (int i = offsets[node]; i < offsets[node + 1]; i++) action.accept(predecessors[i]);
    }
}
