package net.methanium.veiled.infrastructure.navigation.graph;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import net.minecraft.world.phys.Vec3;

public record NavigationNode(int id, Vec3 position, NavigationNodeKind kind) {
    public NavigationNode { java.util.Objects.requireNonNull(kind); }
    public NavigationNode(int id, Vec3 position) { this(id, position, NavigationNodeKind.GROUND); }
}
