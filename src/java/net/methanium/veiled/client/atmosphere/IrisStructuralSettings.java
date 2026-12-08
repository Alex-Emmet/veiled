package net.methanium.veiled.client.atmosphere;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gl.shader.ShaderCompileException;
import net.irisshaders.iris.gui.screen.ShaderPackScreen;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.methanium.veiled.mixin.client.temporal.IrisShaderOptionResetAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public final class IrisStructuralSettings {
    private static final String NO_USABLE_PIPELINE = "Iris did not load a usable shader pipeline";

    private static Attempt applying;
    private static Attempt pending;
    private static Attempt reloading;
    private static Draft rejected;
    private static boolean restoring;
    private static String restoreFailure;

    static {
        ClientTickEvents.END_CLIENT_TICK.register(client -> finishPending());
    }

    private IrisStructuralSettings() {}

    public static void retry(ShaderPackScreen screen) {
        var draft = rejected;
        if (draft == null || draft.screen().get() != screen || !draft.pack().equals(Iris.getCurrentPackName())) return;
        if (!Iris.shouldResetShaderPackOptionsOnNextReload()) {
            var queue = Iris.getShaderPackOptionQueue();
            if (draft.reset() && queue.isEmpty()) Iris.resetShaderPackOptionsOnNextReload();
            else draft.options().forEach(queue::putIfAbsent);
        }
    }

    public static void apply(ShaderPackScreen screen, Runnable applyChanges) {
        if (pending != null && pending.rendered) finishPending();

        String pack = Iris.getCurrentPackName();
        var queue = Iris.getShaderPackOptionQueue();
        boolean reset = Iris.shouldResetShaderPackOptionsOnNextReload();
        if (!reset && pending != null && pending.failure == null && pending.candidate == Iris.getCurrentPack().orElse(null)) {
            inheritRequested(pending.candidate, queue);
        }
        if (pending != null) recordOutcome(pending, "superseded");
        pending = null;
        rejected = null;

        var attempt = new Attempt(new Draft(pack, reset ? Map.of() : Map.copyOf(queue), reset, new WeakReference<>(screen)));
        applying = attempt;
        try {
            applyChanges.run();
        } catch (RuntimeException failure) {
            if (attempt.failure == null) {
                attempt.failure = describe(failure);
                attempt.failurePhase = "apply_options";
            }
            LogUtils.getLogger().warn("Could not apply shader settings", failure);
        } finally {
            applying = null;
            queue.clear();
            IrisShaderOptionResetAccessor.veiled$setReset(false);
        }

        attempt.candidate = Iris.getCurrentPack().orElse(null);
        if (attempt.failure == null && (Iris.isFallback() || attempt.save == null || attempt.candidate == null)) {
            attempt.failure = NO_USABLE_PIPELINE;
            attempt.failurePhase = "prepare_pipeline";
        }

        if (attempt.failure != null) recover(attempt, "screen.veiled.renderer.apply_failed");
        else pending = attempt;
    }

    private static void inheritRequested(ShaderPack pack, Map<String, String> queue) {
        var requested = pack instanceof IrisShaderOptionsAccess access ? access.veiled$requestedShaderOptions() : null;
        if (requested == null) requested = pack.getShaderPackOptions();

        var schema = requested.getOptionSet();
        var values = requested.getOptionValues();
        for (String name : schema.getBooleanOptions().keySet()) {
            queue.putIfAbsent(name, Boolean.toString(values.getBooleanValueOrDefault(name)));
        }
        for (String name : schema.getStringOptions().keySet()) {
            queue.putIfAbsent(name, values.getStringValueOrDefault(name));
        }
    }

    public static boolean deferSave(Path path, Properties options) {
        if (restoring) return true;
        var attempt = applying != null ? applying : reloadAttempt(path);
        if (attempt == null) return false;

        attempt.save = new Save(path, options);
        return true;
    }

    public static Properties reloadOptions(Path path, Properties saved) {
        var attempt = reloadAttempt(path);
        if (attempt == null) return saved;

        var options = new Properties();
        options.putAll(attempt.save.options());
        return options;
    }

    private static Attempt reloadAttempt(Path path) {
        return reloading != null && reloading.save.path().equals(path) ? reloading : null;
    }

    public static void beginReload() {
        if (applying == null && !restoring) {
            reloading = currentAttempt();
            if (reloading != null && reloading.failure == null) {
                reloading.rendered = false;
                reloading.worldRendered = null;
            } else {
                reloading = null;
            }
        }

        var attempt = applying != null ? applying : reloading;
        if (attempt != null) attempt.operation = RendererReloadDiagnostics.progress().operation();
    }

    public static void endReload() {
        var attempt = reloading;
        reloading = null;
        if (attempt == null) return;

        if (!Iris.getIrisConfig().areShadersEnabled()
                || Iris.getIrisConfig().getShaderPackName().filter(attempt.draft.pack()::equals).isEmpty()) return;

        attempt.candidate = Iris.getCurrentPack().orElse(null);
        if (attempt.failure == null && (Iris.isFallback() || attempt.candidate == null)) {
            attempt.failure = NO_USABLE_PIPELINE;
            attempt.failurePhase = "prepare_pipeline";
        }
    }

    public static boolean recordLoadFailure(Exception failure) {
        if (restoring) {
            restoreFailure = describe(failure);
            return true;
        }

        var attempt = applying != null ? applying : reloading != null ? reloading : currentAttempt();
        if (attempt == null || attempt.rendered) return false;

        attempt.failure = describe(failure);
        var progress = RendererReloadDiagnostics.progress();
        attempt.failurePhase = progress == null ? "load_pack" : progress.phase();
        return true;
    }

    public static boolean preparePrimaryFrame() {
        var attempt = currentAttempt();
        if (attempt == null || attempt.rendered) return true;
        if (attempt.failure != null) return false;

        attempt.worldRendered = null;
        Object pipeline;
        try {
            pipeline = Iris.getPipelineManager().preparePipeline(Iris.getCurrentDimension());
        } catch (RuntimeException failure) {
            attempt.failure = describe(failure);
            attempt.failurePhase = "prepare_pipeline";
            LogUtils.getLogger().warn("Could not prepare shader settings for the first frame", failure);
            return false;
        }
        if (!Iris.isFallback() && pipeline instanceof IrisRenderingPipeline) return true;

        if (attempt.failure == null) {
            attempt.failure = NO_USABLE_PIPELINE;
            attempt.failurePhase = "prepare_pipeline";
        }
        RendererReloadDiagnostics.endPrimaryWorldRender(pipeline, false);
        return false;
    }

    public static boolean rejectFirstDraw(Object pipeline, ShaderCompileException failure) {
        var attempt = currentAttempt();
        if (attempt == null || attempt.rendered || pipeline != Iris.getPipelineManager().getPipelineNullable()) return false;
        attempt.failure = describe(failure);
        attempt.failurePhase = "first_draw";
        LogUtils.getLogger().warn("Could not draw the first frame with the new shader settings", failure);
        return true;
    }

    public static boolean primaryDrawFailed(Object pipeline) {
        var attempt = currentAttempt();
        return attempt != null && attempt.failure != null && pipeline == Iris.getPipelineManager().getPipelineNullable();
    }

    public static void primaryWorldRendered(Object pipeline) {
        var attempt = currentAttempt();
        if (attempt == null || attempt.failure != null || attempt.rendered) return;

        if (Iris.isFallback()) {
            attempt.failure = "Iris fell back while drawing the world";
            attempt.failurePhase = "first_draw";
        } else if (pipeline instanceof IrisRenderingPipeline irisPipeline) attempt.worldRendered = irisPipeline;
    }

    public static void primaryFrameRendered(Object pipeline) {
        var attempt = currentAttempt();
        if (attempt != null && pipeline == attempt.worldRendered && attempt.failure == null) attempt.rendered = true;
    }

    static boolean awaitingCommit() {
        return pending != null;
    }

    private static Attempt currentAttempt() {
        return pending != null && pending.candidate == Iris.getCurrentPack().orElse(null) ? pending : null;
    }

    private static void finishPending() {
        var attempt = currentAttempt();
        if (attempt == null) {
            if (pending != null) recordOutcome(pending, "superseded");
            pending = null;
        } else if (attempt.failure != null) {
            pending = null;
            recover(attempt, "screen.veiled.renderer.apply_failed");
        } else if (attempt.rendered) {
            pending = null;
            try {
                attempt.save.write();
                recordOutcome(attempt, "applied");
            } catch (IOException | SecurityException failure) {
                attempt.failure = describe(failure);
                attempt.failurePhase = "save_options";
                LogUtils.getLogger().warn("Could not save shader settings", failure);
                recover(attempt, "screen.veiled.renderer.save_failed");
            }
        }
    }

    private static String describe(Throwable failure) {
        return Objects.toString(failure.getLocalizedMessage(), failure.getClass().getSimpleName());
    }

    private static void recover(Attempt attempt, String message) {
        var draft = attempt.draft;
        if (!Iris.getIrisConfig().areShadersEnabled()
                || Iris.getIrisConfig().getShaderPackName().filter(draft.pack()::equals).isEmpty()) {
            recordOutcome(attempt, "superseded");
            return;
        }

        var queue = Iris.getShaderPackOptionQueue();
        var queued = Map.copyOf(queue);
        boolean reset = Iris.shouldResetShaderPackOptionsOnNextReload();
        queue.clear();
        IrisShaderOptionResetAccessor.veiled$setReset(false);
        restoring = true;

        var reason = Component.translatable(message, attempt.failure);
        restoreFailure = null;
        var client = Minecraft.getInstance();
        try {
            Iris.reload();
            if (restoreFailure == null && (Iris.isFallback() || Iris.getCurrentPack().isEmpty()
                    || !draft.pack().equals(Iris.getCurrentPackName())
                    || client.level != null && !(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline))) {
                restoreFailure = NO_USABLE_PIPELINE;
            }
        } catch (IOException | RuntimeException failure) {
            restoreFailure = describe(failure);
            LogUtils.getLogger().warn("Could not restore the last saved shader configuration", failure);
        } finally {
            restoring = false;
            queue.putAll(queued);
            IrisShaderOptionResetAccessor.veiled$setReset(reset);
        }

        if (restoreFailure != null) {
            LogUtils.getLogger().warn("Could not restore shader settings for {}. {}", draft.pack(), restoreFailure);
            reason = Component.translatable("screen.veiled.renderer.restore_failed", reason, restoreFailure);
        }
        recordOutcome(attempt, restoreFailure == null ? "saved_options_restored"
            : Iris.isFallback() ? "iris_fallback" : "restore_failed");
        rejected = draft;
        var screen = draft.screen().get();
        if (screen != null && client.gui.screen() == screen) {
            screen.refreshForChangedPack();
            screen.displayNotification(reason);
        } else if (client.player != null) {
            client.player.sendSystemMessage(reason);
        }
    }

    private static void recordOutcome(Attempt attempt, String outcome) {
        RendererReloadDiagnostics.structuralOutcome(attempt.operation, attempt.failurePhase, outcome);
    }

    private record Draft(String pack, Map<String, String> options, boolean reset, WeakReference<ShaderPackScreen> screen) {}

    private record Save(Path path, Properties options) {
        void write() throws IOException {
            if (options.isEmpty()) {
                Files.deleteIfExists(path);
                return;
            }

            var temp = Files.createTempFile(path.getParent(), "iris-options-", ".tmp");
            try {
                try (var stream = Files.newOutputStream(temp)) {
                    options.store(stream, null);
                }
                Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException | RuntimeException failure) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException | RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        }
    }

    private static final class Attempt {
        final Draft draft;
        ShaderPack candidate;
        Save save;
        String failure;
        String failurePhase;
        long operation;
        IrisRenderingPipeline worldRendered;
        boolean rendered;

        Attempt(Draft draft) {
            this.draft = draft;
        }
    }
}
