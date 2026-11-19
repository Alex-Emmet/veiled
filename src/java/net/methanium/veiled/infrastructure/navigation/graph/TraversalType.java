package net.methanium.veiled.infrastructure.navigation.graph;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


public enum TraversalType {
    WALK(1), JUMP(2), CLIMB(3);

    private final int id;

    TraversalType(int id) { this.id = id; }

    public int id() { return id; }

    public static TraversalType fromId(int id) {
        for (var type : values()) if (type.id == id) return type;
        throw new IllegalArgumentException("Unknown traversal type: " + id);
    }
}
