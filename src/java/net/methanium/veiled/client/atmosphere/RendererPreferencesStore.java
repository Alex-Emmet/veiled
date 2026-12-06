package net.methanium.veiled.client.atmosphere;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.atmosphere.ClientRendererParameters.Snapshot;
import net.minecraft.client.Minecraft;

public final class RendererPreferencesStore {
    enum Status { LOADING, READY, READ_ONLY }

    private static final int SCHEMA = 1;
    private static final RendererPreferencesStore INSTANCE = new RendererPreferencesStore();

    private final Path path = FabricLoader.getInstance().getConfigDir().resolve("veiled/renderer-preferences.json");
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        var thread = new Thread(task, "veiled-renderer-preferences");
        thread.setDaemon(true);
        return thread;
    });

    private boolean loaded;
    private boolean writable;
    private boolean documentExists;
    private volatile boolean closing;
    private Snapshot legacy;
    private Snapshot pending;
    private Throwable writeFailure;
    private boolean writing;
    private int retryTicks;
    private CompletableFuture<Void> stopped;

    private RendererPreferencesStore() {}

    public static void register() {
        ClientLifecycleEvents.CLIENT_STARTED.register(INSTANCE::load);
        ClientTickEvents.END_CLIENT_TICK.register(client -> INSTANCE.retry());
    }

    static Status status() {
        if (!INSTANCE.loaded) return Status.LOADING;
        return INSTANCE.writable && !INSTANCE.closing ? Status.READY : Status.READ_ONLY;
    }

    public static boolean ready() {
        return status() == Status.READY;
    }

    public static void set(RendererRuntimeSetting setting, int value) {
        if (!ready()) return;
        var next = ClientRendererParameters.snapshot().with(setting, value);
        if (ClientRendererParameters.publish(next)) INSTANCE.save(next);
    }

    public static void observeLegacy(Map<String, String> savedOptions) {
        var snapshot = new Snapshot(Map.of());
        for (var setting : RendererRuntimeSetting.values()) {
            String saved = savedOptions.get(setting.name());
            if (saved == null) continue;
            try {
                snapshot = snapshot.with(setting, Integer.parseInt(saved));
            } catch (IllegalArgumentException ignored) {
                Veiled.LOGGER.warn("Ignoring invalid legacy shader option {}", setting);
            }
        }
        var legacy = snapshot;
        Minecraft.getInstance().execute(() -> {
            if (INSTANCE.closing || INSTANCE.documentExists) return;
            INSTANCE.legacy = legacy;
            INSTANCE.migrate();
        });
    }

    private void load(Minecraft client) {
        var starting = ClientRendererParameters.snapshot();
        worker.execute(() -> {
            try {
                var document = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
                if (document.get("schemaVersion").getAsBigDecimal().intValueExact() != SCHEMA) {
                    throw new IllegalArgumentException("Unsupported renderer preference schema");
                }
                var values = document.getAsJsonObject("values");
                var snapshot = new Snapshot(Map.of());
                for (var setting : RendererRuntimeSetting.values()) {
                    if (values.has(setting.name())) {
                        snapshot = snapshot.with(setting, values.get(setting.name()).getAsBigDecimal().intValueExact());
                    }
                }
                var result = snapshot;
                client.execute(() -> finishLoad(starting, result, true));
            } catch (NoSuchFileException absent) {
                client.execute(() -> finishLoad(starting, null, true));
            } catch (IOException | RuntimeException failure) {
                Veiled.LOGGER.warn("Could not read renderer preferences", failure);
                client.execute(() -> finishLoad(starting, null, false));
            }
        });
    }

    private void finishLoad(Snapshot starting, Snapshot result, boolean canWrite) {
        if (closing || ClientRendererParameters.snapshot() != starting) return;

        loaded = true;
        writable = canWrite;
        documentExists = result != null;
        if (result != null) {
            legacy = null;
            ClientRendererParameters.publish(result);
        } else {
            migrate();
        }
    }

    private void migrate() {
        if (!loaded || !writable || documentExists || legacy == null) return;

        var snapshot = legacy;
        legacy = null;
        ClientRendererParameters.publish(snapshot);
        save(snapshot);
    }

    private synchronized void save(Snapshot snapshot) {
        documentExists = true;
        pending = snapshot;
        startWrite();
    }

    private synchronized void retry() {
        if (closing || writeFailure == null || ++retryTicks < 100) return;

        retryTicks = 0;
        startWrite();
    }

    private void startWrite() {
        if (!writing && pending != null) {
            writing = true;
            worker.execute(this::drain);
        }
    }

    private synchronized Snapshot takePending() {
        var snapshot = pending;
        pending = null;
        if (snapshot == null) writing = false;
        return snapshot;
    }

    private void drain() {
        Snapshot snapshot;
        while ((snapshot = takePending()) != null) {
            try {
                write(snapshot);
                synchronized (this) {
                    writeFailure = null;
                    retryTicks = 0;
                }
            } catch (IOException | RuntimeException failure) {
                Veiled.LOGGER.warn("Could not save renderer preferences", failure);
                synchronized (this) {
                    if (pending == null) pending = snapshot;
                    writeFailure = failure;
                    writing = false;
                }
                return;
            }
        }
    }

    private void write(Snapshot snapshot) throws IOException {
        var document = new JsonObject();
        var values = new JsonObject();
        snapshot.values().forEach((setting, value) -> values.addProperty(setting.name(), value));
        document.addProperty("schemaVersion", SCHEMA);
        document.add("values", values);

        Files.createDirectories(path.getParent());
        var temp = Files.createTempFile(path.getParent(), "renderer-preferences-", ".tmp");
        try {
            Files.writeString(temp, document + "\n");
            try {
                Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public static CompletableFuture<Void> quiesce() {
        return INSTANCE.close();
    }

    private synchronized CompletableFuture<Void> close() {
        if (stopped != null) return stopped;
        closing = true;
        stopped = new CompletableFuture<>();
        worker.execute(() -> {
            synchronized (this) {
                writing = true;
            }
            drain();
            synchronized (this) {
                if (pending == null) stopped.complete(null);
                else stopped.completeExceptionally(writeFailure);
            }
        });
        worker.shutdown();
        return stopped;
    }
}
