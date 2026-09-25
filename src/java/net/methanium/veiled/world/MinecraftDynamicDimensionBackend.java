package net.methanium.veiled.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;

import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.mixin.MinecraftServerWorldAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.LevelStorageSource;

/** Owns the version-specific creation and attachment of disposable runtime levels. */
public final class MinecraftDynamicDimensionBackend implements DynamicDimensionBackend {
    private record RuntimeLevel(
        ServerLevel level,
        LevelStorageSource.LevelStorageAccess storage,
        ResourceKey<Level> key,
        Path root,
        String stemSourceId
    ) {}

    private record TemplateSource(Path dimensionData, String stemSourceId) {}

    private final MinecraftServer server;
    private final Path runtimeRoot;
    private final LevelStorageSource runtimeStorage;
    private final WorldTemplateStore templates;
    private final ServerLevelLifecycle lifecycle;
    private final Map<String, RuntimeLevel> active = new java.util.HashMap<>();

    public MinecraftDynamicDimensionBackend(MinecraftServer server) {
        this(server, new MinecraftServerLevelLifecycle(server), new WorldTemplateStore(FabricLoader.getInstance().getGameDir()
            .resolve("veiled-worlds").resolve("templates")),
            FabricLoader.getInstance().getGameDir().resolve("veiled-worlds").resolve("runtime"));
    }

    public MinecraftDynamicDimensionBackend(MinecraftServer server, ServerLevelLifecycle lifecycle,
            WorldTemplateStore templates, Path runtimeRoot) {
        this.server = server;
        this.lifecycle = lifecycle;
        this.runtimeRoot = runtimeRoot;
        this.templates = templates;
        runtimeStorage = LevelStorageSource.createDefault(runtimeRoot);
        try {
            Files.createDirectories(runtimeRoot);
            try (var worlds = Files.list(runtimeRoot)) {
                for (Path world : worlds.toList()) deleteTree(world);
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Could not remove stale Veiled runtime worlds", exception);
        }
    }

    @Override
    public ServerLevel cloneWorld(String sourceId, String targetId) {
        return cloneWorld(new WorldSource.ExistingLevel(sourceId), targetId);
    }

    @Override
    public ServerLevel cloneWorld(WorldSource source, String targetId) {
        try {
            requireServerThread();
            TemplateSource template = source instanceof WorldSource.Template managed
                ? templateSource(managed.templateId(), managed.revision()) : null;
            String sourceId = source instanceof WorldSource.Template managed ? managed.templateId()
                : source instanceof WorldSource.ExistingLevel existing ? existing.levelId() : "world directory";
            if (source instanceof WorldSource.Template && template == null) {
                throw new IllegalStateException("Missing map template revision: " + sourceId);
            }
            String stemSourceId = template != null ? template.stemSourceId()
                : source instanceof WorldSource.Directory directory ? directory.stemSourceId() : sourceId;
            ResourceKey<Level> sourceKey = levelKey(stemSourceId);
            Identifier targetIdentifier = runtimeIdentifier(targetId);
            ResourceKey<Level> targetKey = ResourceKey.create(Registries.DIMENSION, targetIdentifier);
            if (server.getLevel(targetKey) != null || active.containsKey(targetId)) {
                throw new IllegalStateException("Runtime dimension already exists: " + targetId);
            }

            ResourceKey<LevelStem> stemKey = ResourceKey.create(Registries.LEVEL_STEM, sourceKey.identifier());
            LevelStem stem = server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM)
                .getValue(stemKey);
            if (stem == null) throw new IllegalStateException("Unknown map dimension template: " + sourceId);

            Path root = runtimeRoot.resolve(targetId);
            Files.createDirectories(root);
            LevelStorageSource.LevelStorageAccess storage = runtimeStorage.createAccess(targetId);
            ServerLevel attached = null;
            try {
                Path sourceDimension = template != null ? template.dimensionData()
                    : source instanceof WorldSource.Directory directory
                        ? validateWorldDirectory(directory.path()).resolve("region")
                        : ((MinecraftServerWorldAccess) server).veiled$storageAccess().getDimensionPath(sourceKey);
                Path targetDimension = storage.getDimensionPath(targetKey);
                copyDirectory(sourceDimension, targetDimension);

                long seed = server.getWorldGenSettings().options().seed();
                ServerLevel level = lifecycle.attach(storage, targetKey, stem);
                attached = level;
                active.put(targetId, new RuntimeLevel(level, storage, targetKey, root, stemSourceId));
                storage.saveDataTag(server.getWorldData());
                return level;
            } catch (Throwable failure) {
                active.remove(targetId);
                if (attached != null) {
                    try { lifecycle.detach(targetKey, attached); }
                    catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
                }
                storage.safeClose();
                try {
                    deleteTree(root);
                } catch (Throwable cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        } catch (Throwable failure) {
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException(failure);
        }
    }

    @Override
    public void saveWorld(String id) {
        try {
            requireServerThread();
            RuntimeLevel runtime = requireRuntime(id);
            runtime.level().save(null, true, false);
            runtime.storage().saveDataTag(server.getWorldData());
        } catch (Throwable failure) {
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException(failure);
        }
    }

    @Override
    public void deleteWorld(String id) {
        try {
            requireServerThread();
            RuntimeLevel runtime = active.get(id);
            if (runtime == null) return;
            if (!runtime.level().players().isEmpty()) {
                throw new IllegalStateException("Cannot unload a dimension containing players: " + id);
            }
            active.remove(id, runtime);
            lifecycle.detach(runtime.key(), runtime.level());
            runtime.storage().close();
            deleteTree(runtime.root());
        } catch (Throwable failure) {
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException(failure);
        }
    }

    @Override
    public void publishTemplateRevision(String targetId, long revision, String sourceId) {
        try {
            requireServerThread();
            RuntimeLevel source = requireRuntime(sourceId);
            saveWorld(sourceId);
            templates.publish(targetId, revision,
                source.storage().getDimensionPath(source.key()), source.stemSourceId());
        } catch (Throwable failure) {
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException(failure);
        }
    }

    @Override
    public void deleteTemplateRevision(String templateId, long revision) {
        templates.delete(templateId, revision);
    }

    @Override
    public WorldState state(String id) {
        return state(id, 0L);
    }

    @Override
    public WorldState state(String id, long revision) {
        try {
            TemplateSource template = templateSource(id, revision);
            if (template != null) return hasStem(template.stemSourceId()) ? WorldState.READY : WorldState.UNAVAILABLE;
            ResourceKey<Level> key = levelKey(id);
            if (!hasStem(key.identifier().toString())) return WorldState.UNAVAILABLE;
            return server.getLevel(key) == null ? WorldState.UNLOADED : WorldState.READY;
        } catch (RuntimeException exception) {
            return WorldState.UNAVAILABLE;
        }
    }

    private RuntimeLevel requireRuntime(String id) {
        RuntimeLevel runtime = active.get(id);
        if (runtime == null) throw new IllegalStateException("No runtime dimension lease: " + id);
        return runtime;
    }

    private TemplateSource templateSource(String id, long revision) {
        if (templates.exists(id, revision)) {
            var descriptor = templates.require(id, revision);
            return new TemplateSource(descriptor.dimension(), descriptor.stemSourceId());
        }
        Path template = templatePath(id);
        Path stem = template.resolve("stem");
        Path data = template.resolve("dimension");
        if (!Files.isRegularFile(stem) || !Files.isDirectory(data)) return null;
        try {
            return new TemplateSource(data, Files.readString(stem).trim());
        } catch (IOException exception) {
            throw new IllegalStateException("Could not read map template " + id, exception);
        }
    }

    private boolean hasStem(String id) {
        try {
            ResourceKey<LevelStem> key = ResourceKey.create(Registries.LEVEL_STEM, Identifier.parse(id));
            return server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM).getValue(key) != null;
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private Path templatePath(String id) {
        // Legacy unversioned development template fallback.
        String encoded = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(id.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return FabricLoader.getInstance().getConfigDir().resolve("veiled").resolve("map-templates").resolve(encoded);
    }

    private Path validateWorldDirectory(Path requested) throws IOException {
        Path serverFolder = FabricLoader.getInstance().getGameDir().toRealPath();
        Path world = requested.isAbsolute() ? requested.toRealPath() : serverFolder.resolve(requested).toRealPath();
        if (!world.startsWith(serverFolder) || !Files.isDirectory(world.resolve("region"))) {
            throw new IllegalArgumentException("World directory must be a world folder inside the server directory");
        }
        return world;
    }

    private void requireServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("World lifecycle must run on the server thread");
    }

    private static ResourceKey<Level> levelKey(String id) {
        return ResourceKey.create(Registries.DIMENSION, Identifier.parse(id));
    }

    private static Identifier runtimeIdentifier(String id) {
        return Identifier.fromNamespaceAndPath("veiled", "runtime/" + id.replace(':', '/'));
    }

    private static void copyDirectory(Path source, Path target) throws IOException {
        if (!Files.exists(source)) throw new IOException("World template data is missing: " + source);
        try (var paths = Files.walk(source)) {
            paths.forEach(path -> {
                try {
                    Path destination = target.resolve(source.relativize(path));
                    if (Files.isDirectory(path)) Files.createDirectories(destination);
                    else Files.copy(path, destination);
                } catch (IOException exception) {
                    throw new java.io.UncheckedIOException(exception);
                }
            });
        } catch (java.io.UncheckedIOException exception) {
            throw exception.getCause();
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (var paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException exception) {
                    throw new java.io.UncheckedIOException(exception);
                }
            });
        } catch (java.io.UncheckedIOException exception) {
            throw exception.getCause();
        }
    }

    private static void move(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
            Files.move(source, target);
        }
    }
}
