package net.methanium.veiled.infrastructure.navigation.graph;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


public enum NavigationNodeKind {
    GROUND(1), LADDER(2);

    private final int id;

    NavigationNodeKind(int id) { this.id = id; }

    public int id() { return id; }

    public static NavigationNodeKind fromId(int id) {
        return switch (id) {
            case 1 -> GROUND;
            case 2 -> LADDER;
            default -> throw new IllegalArgumentException("Unknown navigation node kind: " + id);
        };
    }
}
