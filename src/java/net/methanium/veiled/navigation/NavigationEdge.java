package net.methanium.veiled.navigation;

import java.util.List;
import net.minecraft.world.phys.Vec3;

public record NavigationEdge(int from, int to, double cost, List<Vec3> passage, List<Integer> portals) {
    public NavigationEdge { passage = List.copyOf(passage); portals = List.copyOf(portals); }
}
