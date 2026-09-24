package net.methanium.veiled.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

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
import net.minecraft.world.level.storage.DerivedLevelData;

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
    private final Path templateRoot;
    private final LevelStorageSource runtimeStorage;
    private final Map<String, RuntimeLevel> active = new java.util.HashMap<>();

    public MinecraftDynamicDimensionBackend(MinecraftServer server) {
        this.server = server;
        runtimeRoot = FabricLoader.getInstance().getConfigDir().resolve("veiled").resolve("runtime-worlds");
        templateRoot = FabricLoader.getInstance().getConfigDir().resolve("veiled").resolve("map-templates");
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
    public CompletableFuture<ServerLevel> cloneWorld(String sourceId, String targetId) {
        try {
            requireServerThread();
            TemplateSource template = templateSource(sourceId);
            String stemSourceId = template == null ? sourceId : template.stemSourceId();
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
                Path sourceDimension = template == null
                    ? ((MinecraftServerWorldAccess) server).veiled$storageAccess().getDimensionPath(sourceKey)
                    : template.dimensionData();
                Path targetDimension = storage.getDimensionPath(targetKey);
                copyDirectory(sourceDimension, targetDimension);

                long seed = server.getWorldGenSettings().options().seed();
                ServerLevel level = new ServerLevel(server, server, storage,
                    new DerivedLevelData(server.getWorldData(), server.getWorldData().overworldData()), targetKey, stem,
                    server.getWorldData().isDebugWorld(), seed, List.of(), false);
                attached = level;
                ((MinecraftServerWorldAccess) server).veiled$levels().put(targetKey, level);
                active.put(targetId, new RuntimeLevel(level, storage, targetKey, root, stemSourceId));
                storage.saveDataTag(server.getWorldData());
                return CompletableFuture.completedFuture(level);
            } catch (Throwable failure) {
                active.remove(targetId);
                if (attached != null) {
                    ((MinecraftServerWorldAccess) server).veiled$levels().remove(targetKey, attached);
                    try {
                        attached.close();
                    } catch (Throwable cleanup) {
                        failure.addSuppressed(cleanup);
                    }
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
            return CompletableFuture.failedFuture(failure);
        }
    }

    @Override
    public CompletableFuture<Void> saveWorld(String id) {
        try {
            requireServerThread();
            RuntimeLevel runtime = requireRuntime(id);
            runtime.level().save(null, true, false);
            runtime.storage().saveDataTag(server.getWorldData());
            return CompletableFuture.completedFuture(null);
        } catch (Throwable failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    @Override
    public CompletableFuture<Void> deleteWorld(String id) {
        try {
            requireServerThread();
            RuntimeLevel runtime = active.get(id);
            if (runtime == null) return CompletableFuture.completedFuture(null);
            if (!runtime.level().players().isEmpty()) {
                throw new IllegalStateException("Cannot unload a dimension containing players: " + id);
            }
            ((MinecraftServerWorldAccess) server).veiled$levels().remove(runtime.key(), runtime.level());
            runtime.level().close();
            runtime.storage().close();
            deleteTree(runtime.root());
            active.remove(id, runtime);
            return CompletableFuture.completedFuture(null);
        } catch (Throwable failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    @Override
    public CompletableFuture<Void> replaceWorld(String targetId, String sourceId) {
        try {
            requireServerThread();
            ResourceKey<Level> targetKey = levelKey(targetId);
            RuntimeLevel source = requireRuntime(sourceId);
            ResourceKey<LevelStem> targetStemKey = ResourceKey.create(Registries.LEVEL_STEM, targetKey.identifier());
            LevelStem targetStem = server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM)
                .getValue(targetStemKey);
            if (targetStem == null) {
                if (targetId.equals("minecraft:overworld")) throw new IllegalStateException(
                    "The permanent overworld cannot be replaced by an editor runtime");
                Path template = templatePath(targetId);
                Path staging = template.resolveSibling(template.getFileName() + ".staging");
                Path backup = template.resolveSibling(template.getFileName() + ".backup");
                deleteTree(staging);
                deleteTree(backup);
                Files.createDirectories(staging);
                Path data = staging.resolve("dimension");
                copyDirectory(source.storage().getDimensionPath(source.key()), data);
                Files.writeString(staging.resolve("stem"), source.stemSourceId());
                boolean hadTemplate = Files.exists(template);
                if (hadTemplate) move(template, backup);
                try {
                    move(staging, template);
                } catch (Throwable failure) {
                    if (hadTemplate && Files.exists(backup)) move(backup, template);
                    throw failure;
                }
                deleteTree(backup);
                return CompletableFuture.completedFuture(null);
            }
            if (targetKey.equals(Level.OVERWORLD)) throw new IllegalStateException(
                "The permanent overworld cannot be replaced by an editor runtime");
            Path target = ((MinecraftServerWorldAccess) server).veiled$storageAccess().getDimensionPath(targetKey);
            ServerLevel loaded = server.getLevel(targetKey);
            LevelStem stem = targetStem;
            if (loaded != null && !loaded.players().isEmpty()) throw new IllegalStateException(
                "Cannot publish while players are in the template dimension: " + targetId);
            Path backup = target.resolveSibling(target.getFileName() + ".veiled-backup");
            deleteTree(backup);
            if (loaded != null) loaded.save(null, true, false);
            if (Files.exists(target)) copyDirectory(target, backup);
            try {
                if (loaded != null) {
                    ((MinecraftServerWorldAccess) server).veiled$levels().remove(targetKey, loaded);
                    loaded.close();
                }
                deleteTree(target);
                copyDirectory(source.storage().getDimensionPath(source.key()), target);
                if (loaded != null) attachTemplate(targetKey, stem);
            } catch (Throwable failure) {
                ServerLevel attached = server.getLevel(targetKey);
                if (attached != null && attached != loaded) {
                    ((MinecraftServerWorldAccess) server).veiled$levels().remove(targetKey, attached);
                    try {
                        attached.close();
                    } catch (Throwable cleanup) {
                        failure.addSuppressed(cleanup);
                    }
                }
                deleteTree(target);
                if (Files.exists(backup)) copyDirectory(backup, target);
                if (loaded != null) attachTemplate(targetKey, stem);
                throw failure;
            }
            deleteTree(backup);
            return CompletableFuture.completedFuture(null);
        } catch (Throwable failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    @Override
    public WorldState state(String id) {
        try {
            TemplateSource template = templateSource(id);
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

    private TemplateSource templateSource(String id) {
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
        String encoded = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(id.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return templateRoot.resolve(encoded);
    }

    private void attachTemplate(ResourceKey<Level> key, LevelStem stem) {
        ServerLevel level = new ServerLevel(server, server,
            ((MinecraftServerWorldAccess) server).veiled$storageAccess(),
            new DerivedLevelData(server.getWorldData(), server.getWorldData().overworldData()), key, stem,
            server.getWorldData().isDebugWorld(), server.getWorldGenSettings().options().seed(), List.of(), false);
        ((MinecraftServerWorldAccess) server).veiled$levels().put(key, level);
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
