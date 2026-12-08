package net.methanium.veiled.spatial.navigation.page;



import net.minecraft.world.phys.Vec3;

public record NavigationNode(int id, Vec3 position, NavigationNodeKind kind) {
    public NavigationNode { java.util.Objects.requireNonNull(kind); }
    public NavigationNode(int id, Vec3 position) { this(id, position, NavigationNodeKind.GROUND); }
}
