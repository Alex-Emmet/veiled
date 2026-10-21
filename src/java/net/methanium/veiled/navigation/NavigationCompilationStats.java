package net.methanium.veiled.navigation;

public record NavigationCompilationStats(long sectionsVisited, long blocksVisited, long candidateColumns,
        long candidateLandings, long validNodes, long candidateEdges, long acceptedEdges, long rejectedEdges,
        long collisionCacheEntries) {}
