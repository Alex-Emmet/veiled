package net.methanium.veiled.client.atmosphere;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import org.lwjgl.opengl.GL20C;

public final class IrisPipelineConstruction {
    private static final ThreadLocal<Resources> CLEANUP = new ThreadLocal<>();

    private IrisPipelineConstruction() {}

    public static IrisRenderingPipeline create(Supplier<IrisRenderingPipeline> constructor) {
        var previous = CLEANUP.get();
        var cleanup = new Resources();
        CLEANUP.set(cleanup);
        try {
            var pipeline = constructor.get();
            // Iris can skip a program while leaving its compiled stages allocated.
            cleanup.shaders.forEach(GL20C::glDeleteShader);
            return pipeline;
        } catch (RuntimeException | Error failure) {
            for (int shader : cleanup.shaders) cleanUp(failure, () -> GL20C.glDeleteShader(shader));
            for (int program : cleanup.programs) cleanUp(failure, () -> GL20C.glDeleteProgram(program));
            for (var destroy : cleanup.owned) cleanUp(failure, destroy);
            throw failure;
        } finally {
            if (previous == null) CLEANUP.remove();
            else CLEANUP.set(previous);
        }
    }

    public static void track(Runnable destroy) {
        var cleanup = CLEANUP.get();
        if (cleanup != null) cleanup.owned.push(destroy);
    }

    public static <T> T tracked(T value, Runnable destroy) {
        track(destroy);
        return value;
    }

    // Runs a GL allocation and deletes the name it recorded if the allocation throws before handing it to an owner.
    public static int deletingOnFailure(int[] recorded, java.util.function.IntSupplier allocate, java.util.function.IntConsumer delete) {
        int outer = recorded[0];
        recorded[0] = 0;
        try {
            return allocate.getAsInt();
        } catch (RuntimeException | Error failure) {
            if (recorded[0] != 0) cleanUp(failure, () -> delete.accept(recorded[0]));
            throw failure;
        } finally {
            recorded[0] = outer;
        }
    }

    // Keeps the original failure when its cleanup also fails.
    public static void cleanUp(Throwable failure, Runnable cleanup) {
        try {
            cleanup.run();
        } catch (RuntimeException | Error cleanupFailure) {
            if (cleanupFailure != failure) failure.addSuppressed(cleanupFailure);
        }
    }

    // A completed nested owner hands back exactly its parts; its own tracked destroy then covers them.
    public static void untrack(Runnable destroy) {
        var cleanup = CLEANUP.get();
        if (cleanup != null) cleanup.owned.removeFirstOccurrence(destroy);
    }

    public static void trackRawProgram(int name) {
        var cleanup = CLEANUP.get();
        if (cleanup != null && name != 0) cleanup.programs.add(name);
    }

    public static void untrackRawProgram(int name) {
        var cleanup = CLEANUP.get();
        if (cleanup != null) cleanup.programs.remove(name);
    }

    public static void trackRawShader(int name) {
        var cleanup = CLEANUP.get();
        if (cleanup != null && name != 0) cleanup.shaders.add(name);
    }

    public static void untrackRawShader(int name) {
        var cleanup = CLEANUP.get();
        if (cleanup != null) cleanup.shaders.remove(name);
    }

    private static final class Resources {
        final ArrayDeque<Runnable> owned = new ArrayDeque<>();
        final Set<Integer> programs = new HashSet<>();
        final Set<Integer> shaders = new HashSet<>();
    }
}
