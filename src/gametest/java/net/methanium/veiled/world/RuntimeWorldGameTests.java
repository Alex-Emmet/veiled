package net.methanium.veiled.world;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

public final class RuntimeWorldGameTests {
    @GameTest(maxTicks = 100)
    public void runtimeTicksAndUnloads(GameTestHelper helper) {
        String id = "tick-" + UUID.randomUUID();
        var server = helper.getLevel().getServer();
        Path runtimeRoot = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
        var backend = new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server),
            new WorldTemplateStore(runtimeRoot.resolve("templates")), runtimeRoot.resolve("runtime"));
        ServerLevel runtime = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), id);
        AtomicInteger ticks = new AtomicInteger();
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if (level == runtime) ticks.incrementAndGet();
        });

        helper.runAfterDelay(10, () -> {
            try {
                if (ticks.get() == 0) throw new AssertionError("Runtime level did not tick");
                if (server.getLevel(runtime.dimension()) != runtime)
                    throw new AssertionError("Runtime level was not registered");
            } finally {
                backend.deleteWorld(id);
            }
            if (server.getLevel(runtime.dimension()) != null || server.levelKeys().contains(runtime.dimension()))
                throw new AssertionError("Runtime level remained registered after unload");
            for (ServerLevel level : server.getAllLevels()) {
                if (level == runtime) throw new AssertionError("Unloaded level remained in server iteration");
            }
            Path root = runtimeRoot.resolve("runtime").resolve(id);
            if (Files.exists(root)) throw new AssertionError("Runtime storage remained after unload");
            int ticksAtUnload = ticks.get();
            helper.runAfterDelay(10, () -> {
                if (ticks.get() != ticksAtUnload) throw new AssertionError("Unloaded level kept ticking");
                helper.succeed();
            });
        });
    }

    @GameTest(maxTicks = 100)
    public void publishedTemplateRestoresSavedBlocks(GameTestHelper helper) {
        String id = UUID.randomUUID().toString();
        String templateId = "gametest-" + id;
        String sourceId = "source-" + id;
        String restoredId = "restored-" + id;
        var server = helper.getLevel().getServer();
        Path root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
        var backend = new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server),
            new WorldTemplateStore(root.resolve("templates")), root.resolve("runtime"));
        ServerLevel source = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), sourceId);
        BlockPos marker = new BlockPos(0, 80, 0);
        try {
            source.getChunkAt(marker);
            source.setBlockAndUpdate(marker, Blocks.GOLD_BLOCK.defaultBlockState());
            backend.publishTemplateRevision(templateId, 1, sourceId);
            if (backend.templateState(templateId, 1) != WorldState.AVAILABLE)
                throw new AssertionError("Published template is unavailable");
        } finally {
            backend.deleteWorld(sourceId);
        }

        try {
            ServerLevel restored = backend.cloneWorld(new WorldSource.Template(templateId, 1), restoredId);
            if (!restored.getBlockState(marker).is(Blocks.GOLD_BLOCK))
                throw new AssertionError("Saved block was not restored from the template");
        } finally {
            backend.deleteWorld(restoredId);
            backend.deleteTemplateRevision(templateId, 1);
        }
        if (backend.templateState(templateId, 1) != WorldState.UNAVAILABLE)
            throw new AssertionError("Deleted template revision is still available");
        helper.succeed();
    }
}
