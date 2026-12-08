package net.methanium.veiled.client.atmosphere.scene;

import net.minecraft.client.resources.model.cuboid.CuboidModel;
import net.minecraft.client.resources.model.cuboid.CuboidModelElement;
import net.minecraft.client.resources.model.cuboid.UnbakedCuboidGeometry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.joml.Vector3f;

// Exterior proofs assume no block geometry reaches past the column inset, which only vetted resource sources guarantee.
final class ExteriorGeometrySources {
    private ExteriorGeometrySources() {}

    static boolean compatible(ResourceManager resources) {
        // Blockstate definitions merge across the whole stack, so every layer must be trusted.
        return BuiltInRegistries.BLOCK.keySet().stream().allMatch(id ->
                id.getNamespace().equals("minecraft") || id.getNamespace().equals("veiled"))
            && resources.listResourceStacks("blockstates", id -> true).entrySet().stream().allMatch(entry ->
                entry.getValue().stream().allMatch(layer -> layer.sourcePackId().equals(
                    entry.getKey().getNamespace().equals("minecraft") ? "vanilla" : "veiled")))
            && resources.listResources("models", id -> id.getNamespace().equals("minecraft")
                    || id.getNamespace().equals("veiled")).entrySet().stream().allMatch(entry ->
                trustedModel(entry.getKey().getNamespace(), entry.getValue()));
    }

    private static boolean trustedModel(String namespace, Resource model) {
        String pack = model.sourcePackId();
        if (!namespace.equals("minecraft")) return pack.equals("veiled");
        if (pack.equals("vanilla")) return true;
        // Iris requires Sodium, whose vanilla model fixes are admitted only while their baked boxes stay within a block of the cell.
        if (!pack.equals("sodium")) return false;
        try (var reader = model.openAsReader()) {
            var parsed = CuboidModel.fromStream(reader);
            var parent = parsed.parent();
            if (parent != null && !parent.getNamespace().equals("minecraft") && !parent.getNamespace().equals("veiled")) return false;
            if (!(parsed.geometry() instanceof UnbakedCuboidGeometry cuboid)) return parsed.geometry() == null;
            for (var element : cuboid.elements()) {
                if (!bakedWithinReach(element)) return false;
            }
            return true;
        } catch (java.io.IOException | RuntimeException unreadable) {
            return false;
        }
    }

    // Applies the element rotation the way FaceBakery bakes each corner, in block units.
    private static boolean bakedWithinReach(CuboidModelElement element) {
        var from = element.from();
        var to = element.to();
        var rotation = element.rotation();
        for (int corner = 0; corner < 8; corner++) {
            var point = new Vector3f((corner & 1) == 0 ? from.x() : to.x(), (corner & 2) == 0 ? from.y() : to.y(),
                (corner & 4) == 0 ? from.z() : to.z()).div(16.0f);
            if (rotation != null) rotation.transform().transformPosition(point.sub(rotation.origin())).add(rotation.origin());
            if (!(point.x >= -1.0f && point.x <= 2.0f && point.y >= -1.0f && point.y <= 2.0f && point.z >= -1.0f && point.z <= 2.0f)) {
                return false;
            }
        }
        return true;
    }
}
