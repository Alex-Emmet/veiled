package net.methanium.veiled.client.navigation;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;

final class DestinationRing {
    static final int SIDES = 96;
    static final double BAND_WIDTH = .16;
    static final double MAX_RELATIVE_WIDTH = .5;
    static final List<RouteSurface.Vertex> VERTICES = vertices();

    private DestinationRing() {}

    private static List<RouteSurface.Vertex> vertices() {
        var vertices = new ArrayList<RouteSurface.Vertex>(2 * (SIDES + 1));
        for (int i = 0; i <= SIDES; i++) {
            double turn = i / (double) SIDES;
            double angle = i == SIDES ? 0 : turn * 2 * Math.PI;
            var direction = new Vec3(Math.cos(angle), 0, Math.sin(angle));
            vertices.add(new RouteSurface.Vertex(direction, turn, 0));
            vertices.add(new RouteSurface.Vertex(direction, turn, 1));
        }
        return List.copyOf(vertices);
    }

    static int index(int index) {
        return 2 * (index / 6) + switch (index % 6) {
            case 0, 3 -> 0;
            case 1 -> 1;
            case 2, 4 -> 3;
            default -> 2;
        };
    }
}
