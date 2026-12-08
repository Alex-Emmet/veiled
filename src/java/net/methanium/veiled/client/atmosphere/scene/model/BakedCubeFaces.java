package net.methanium.veiled.client.atmosphere.scene.model;

import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_CUBE_CAPACITY;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.atmosphere.scene.model.OpticalModelCompiler.CompileResult;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.block.dispatch.SingleVariant;
import net.minecraft.client.renderer.block.dispatch.WeightedVariants;
import net.minecraft.client.renderer.block.dispatch.multipart.MultiPartModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;

public final class BakedCubeFaces implements AutoCloseable {
    private static final int MAX_PENDING = 32;
    private static final int CACHE_CAPACITY = 4 * SCENE_CUBE_CAPACITY;

    private final Map<BlockStateModel, Integer> singleModels = new IdentityHashMap<>();
    private final Map<List<BlockStateModelPart>, Integer> combinations = new LinkedHashMap<>();
    private final List<BlockStateModelPart> parts = new ArrayList<>();
    private final RandomSource random = RandomSource.create(0);

    private final ThreadPoolExecutor compiler = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(MAX_PENDING), Thread.ofPlatform().daemon().name("veiled-terrain-mesh").factory());
    private final Map<List<BlockStateModelPart>, CompileJob> pending = new LinkedHashMap<>();
    private final OpticalModelAtlas atlas = new OpticalModelAtlas();
    private int revision;

    public int index(BlockStateModelSet models, BlockState state, BlockPos position) {
        if (state.getRenderShape() != RenderShape.MODEL
                || !state.getFluidState().isEmpty() || state.hasBlockEntity() || state.hasOffsetFunction()) return 0;
        var model = models.get(state);
        return model == models.missingModel() ? 0 : index(model, state.getSeed(position));
    }

    private int index(BlockStateModel model, long seed) {
        Class<?> type = model.getClass();
        boolean single = type == SingleVariant.class;
        if (!single && type != WeightedVariants.class && type != MultiPartModel.class) return 0;
        if (single) {
            var cached = singleModels.get(model);
            if (cached != null) return atlas.touch(cached);
        }

        random.setSeed(seed);
        parts.clear();
        model.collectParts(random, parts);
        var cached = combinations.get(parts);
        int index = cached == null ? request() : cached;
        if (index >= 0 && single && singleModels.size() < CACHE_CAPACITY) singleModels.put(model, index);
        return atlas.touch(index);
    }

    private int request() {
        if (pending.containsKey(parts) || pending.size() >= MAX_PENDING) return -1;

        var key = List.copyOf(parts);
        BakedModelCapture.ModelCapture captured;
        try {
            captured = BakedModelCapture.capture(key);
        } catch (RuntimeException failure) {
            quarantine(key, failure);
            revision++;
            return 0;
        }
        if (captured == null) {
            if (combinations.size() < CACHE_CAPACITY) combinations.put(key, 0);
            return 0;
        }
        var geometry = captured.geometry();
        pending.put(key, new CompileJob(compiler.submit(() -> {
            try {
                return OpticalModelCompiler.compile(geometry);
            } catch (RuntimeException failure) {
                return new CompileResult.Failed(failure);
            }
        }), captured.animated()));
        return -1;
    }

    public int publishCompleted() {
        for (var it = pending.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            var job = entry.getValue();
            if (!job.future().isDone()) continue;
            CompileResult result;
            try {
                result = job.future().get();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            } catch (CancellationException cancelled) {
                result = new CompileResult.Cancelled();
            } catch (ExecutionException failed) {
                throw new IllegalStateException("Unable to compile terrain geometry", failed.getCause());
            }
            if (!(result instanceof CompileResult.Supported supported)) {
                if (result instanceof CompileResult.Failed failed) {
                    quarantine(entry.getKey(), failed.cause());
                } else if (!(result instanceof CompileResult.Cancelled)) {
                    cacheModel(entry.getKey(), 0);
                }
                it.remove();
                revision++;
                continue;
            }
            int index = atlas.store(supported.model(), job.animated(), this::forgetRow);
            if (index == 0) continue;

            cacheModel(entry.getKey(), index);
            it.remove();
            revision++;
        }
        return revision;
    }

    private void quarantine(List<BlockStateModelPart> key, RuntimeException cause) {
        cacheModel(key, 0);
        Veiled.LOGGER.warn("Quarantined optical terrain model with {} parts", key.size(), cause);
    }

    private void cacheModel(List<BlockStateModelPart> key, int index) {
        if (combinations.size() == CACHE_CAPACITY) {
            for (var entry = combinations.values().iterator(); entry.hasNext();) {
                if (entry.next() != 0) continue;

                entry.remove();
                break;
            }
        }
        combinations.put(key, index);
    }

    public OpticalModelAtlas atlas() {
        return atlas;
    }

    private void forgetRow(int index) {
        singleModels.values().removeIf(value -> value == index);
        combinations.values().removeIf(value -> value == index);
    }

    public void reset() {
        pending.values().forEach(job -> job.future().cancel(true));
        pending.clear();
        compiler.purge();
        singleModels.clear();
        combinations.clear();
        parts.clear();
        atlas.reset();
    }

    @Override
    public void close() {
        reset();
        compiler.shutdownNow();
    }

    private record CompileJob(Future<CompileResult> future, Map<TextureAtlasSprite, Set<OpticalTextureUse>> animated) {}

}
