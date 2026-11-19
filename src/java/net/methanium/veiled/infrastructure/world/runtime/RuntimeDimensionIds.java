package net.methanium.veiled.infrastructure.world.runtime;

import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

public final class RuntimeDimensionIds {
    public static final String NAMESPACE = "veiled";
    public static final String PATH_PREFIX = "runtime/";

    private RuntimeDimensionIds() {}

    public static Identifier create(String runtimeId) {
        return Identifier.fromNamespaceAndPath(NAMESPACE, PATH_PREFIX + runtimeId.replace(':', '/'));
    }

    public static boolean isRuntime(ServerLevel level) {
        return isRuntime(level.dimension());
    }

    public static boolean isRuntime(ResourceKey<Level> key) {
        return isRuntime(key.identifier());
    }

    public static boolean isRuntime(Identifier id) {
        return id.getNamespace().equals(NAMESPACE) && id.getPath().startsWith(PATH_PREFIX);
    }

    public static boolean isRuntime(String rawId) {
        try {
            return isRuntime(Identifier.parse(rawId));
        } catch (RuntimeException malformed) {
            return false;
        }
    }
}
