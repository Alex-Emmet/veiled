package net.methanium.veiled.client.atmosphere.scene;

import static net.methanium.veiled.client.atmosphere.scene.SceneActorGeometry.store;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.resources.model.geometry.BakedQuad;

final class SceneActorAssets {
    final SceneActorGeometry geometry = new SceneActorGeometry();

    private final Map<Object, Asset> assets = new IdentityHashMap<>();
    private boolean geometryFull;
    private int frame;
    private int generation;

    void clear() {
        generation++;
        geometry.clear();
        assets.clear();
        geometryFull = false;
    }

    int generation() { return generation; }

    void beginFrame() {
        if (geometryFull && assets.values().stream().anyMatch(asset -> frame - asset.lastUsed >= 2)) clear();
        frame++;
    }

    void used(Asset asset) {
        asset.lastUsed = frame;
    }

    Asset quad(BakedQuad quad, boolean canBuild) {
        var existing = assets.get(quad);
        if (existing != null || !canBuild || !reserveGeometry(2)) return existing;

        int first = geometry.count;
        itemTriangle(quad, 0, 1, 2);
        itemTriangle(quad, 2, 3, 0);
        var asset = new Asset(geometry.finish(first));
        assets.put(quad, asset);
        return asset;
    }

    Asset part(ModelPart part, List<ModelPart.Cube> cubes, boolean canBuild) {
        var existing = assets.get(part);
        if (existing != null || !canBuild) return existing;

        int triangleCount = 0;
        for (var cube : cubes) {
            if (cube.getClass() != ModelPart.Cube.class) return null;
            triangleCount += cube.polygons.length * 2;
        }
        if (triangleCount == 0 || !reserveGeometry(triangleCount)) return null;

        int first = geometry.count;
        for (var cube : cubes) {
            for (var polygon : cube.polygons) {
                var quad = polygon.vertices();
                modelTriangle(quad[0], quad[1], quad[2]);
                modelTriangle(quad[2], quad[3], quad[0]);
            }
        }
        var asset = new Asset(geometry.finish(first));
        assets.put(part, asset);
        return asset;
    }

    private void modelTriangle(ModelPart.Vertex a, ModelPart.Vertex b, ModelPart.Vertex c) {
        int offset = geometry.append(a.worldX(), a.worldY(), a.worldZ(), b.worldX(), b.worldY(), b.worldZ(),
            c.worldX(), c.worldY(), c.worldZ());
        store(geometry.rows, offset, a.worldX(), a.worldY(), a.worldZ(), Float.floatToRawIntBits(a.u()));
        store(geometry.rows, offset + 8, b.worldX(), b.worldY(), b.worldZ(), Float.floatToRawIntBits(b.u()));
        store(geometry.rows, offset + 16, c.worldX(), c.worldY(), c.worldZ(), Float.floatToRawIntBits(c.u()));
        geometry.rows[offset + 4] = Float.floatToRawIntBits(a.v());
        geometry.rows[offset + 12] = Float.floatToRawIntBits(b.v());
        geometry.rows[offset + 20] = Float.floatToRawIntBits(c.v());
    }

    private void itemTriangle(BakedQuad quad, int a, int b, int c) {
        var pa = quad.position(a);
        var pb = quad.position(b);
        var pc = quad.position(c);
        int offset = geometry.append(pa.x(), pa.y(), pa.z(), pb.x(), pb.y(), pb.z(), pc.x(), pc.y(), pc.z());
        long uvA = quad.packedUV(a), uvB = quad.packedUV(b), uvC = quad.packedUV(c);
        store(geometry.rows, offset, pa.x(), pa.y(), pa.z(), Float.floatToRawIntBits(UVPair.unpackU(uvA)));
        store(geometry.rows, offset + 8, pb.x(), pb.y(), pb.z(), Float.floatToRawIntBits(UVPair.unpackU(uvB)));
        store(geometry.rows, offset + 16, pc.x(), pc.y(), pc.z(), Float.floatToRawIntBits(UVPair.unpackU(uvC)));
        geometry.rows[offset + 4] = Float.floatToRawIntBits(UVPair.unpackV(uvA));
        geometry.rows[offset + 12] = Float.floatToRawIntBits(UVPair.unpackV(uvB));
        geometry.rows[offset + 20] = Float.floatToRawIntBits(UVPair.unpackV(uvC));
    }

    private boolean reserveGeometry(int count) {
        if (count <= SceneActorGeometry.CAPACITY - geometry.count) return true;
        if (count <= SceneActorGeometry.CAPACITY) geometryFull = true;
        return false;
    }

    static final class Asset {
        final SceneActorGeometry.Root root;
        private int lastUsed;

        private Asset(SceneActorGeometry.Root root) {
            this.root = root;
        }
    }
}
