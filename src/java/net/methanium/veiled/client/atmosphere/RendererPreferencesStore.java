package net.methanium.veiled.client.atmosphere;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.math.BigDecimal;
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

    private static final int SCHEMA = 2;
    private static final RendererPreferencesStore INSTANCE = new RendererPreferencesStore();

    record Document(Snapshot snapshot, int schema) {
        static final RendererRuntimeSetting SHADOW_BIAS = RendererRuntimeSetting.SHADOW_NORMAL_BIAS_TEXELS;

        static Document read(JsonObject json) {
            int version = json.get("schemaVersion").getAsBigDecimal().intValueExact();
            if (version < 1 || version > SCHEMA) throw new IllegalArgumentException("Unsupported renderer preference schema");

            var values = json.getAsJsonObject("values");
            var snapshot = new Snapshot(Map.of());
            for (var setting : RendererRuntimeSetting.values()) {
                if (values.has(setting.name())) {
                    snapshot = snapshot.with(setting, values.get(setting.name()).getAsBigDecimal().intValueExact());
                }
            }
            return new Document(snapshot, values.has(SHADOW_BIAS.name()) ? SCHEMA : version);
        }

        static int parseLegacy(RendererRuntimeSetting setting, String saved) {
            int value = setting == SHADOW_BIAS
                ? new BigDecimal(saved).movePointRight(2).intValueExact()
                : Integer.parseInt(saved);
            return setting.validate(value);
        }

        Document migrate(Snapshot legacy) {
            if (schema == SCHEMA) return this;

            var migrated = schema == 0 ? legacy : snapshot.with(SHADOW_BIAS, legacy.value(SHADOW_BIAS));
            return new Document(migrated, SCHEMA);
        }

        JsonObject json() {
            var document = new JsonObject();
            var values = new JsonObject();
            snapshot.values().forEach((setting, value) -> values.addProperty(setting.name(), value));
            document.addProperty("schemaVersion", schema);
            document.add("values", values);
            return document;
        }
    }

    private final Path path = FabricLoader.getInstance().getConfigDir().resolve("veiled/renderer-preferences.json");
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        var thread = new Thread(task, "veiled-renderer-preferences");
        thread.setDaemon(true);
        return thread;
    });

    private boolean loaded;
    private boolean writable;
    private int schema;
    private volatile boolean closing;
    private Snapshot legacy;
    private Document pending;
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
        boolean changed = ClientRendererParameters.publish(next);
        if (setting == Document.SHADOW_BIAS && INSTANCE.schema < SCHEMA) {
            INSTANCE.schema = SCHEMA;
            INSTANCE.legacy = null;
            INSTANCE.save(next);
        } else if (changed) {
            INSTANCE.save(next);
        }
    }

    public static void observeLegacy(Map<String, String> savedOptions) {
        var snapshot = new Snapshot(Map.of());
        for (var setting : RendererRuntimeSetting.values()) {
            String saved = savedOptions.get(setting.name());
            if (saved == null) continue;
            try {
                snapshot = snapshot.with(setting, Document.parseLegacy(setting, saved));
            } catch (IllegalArgumentException | ArithmeticException ignored) {
                Veiled.LOGGER.warn("Ignoring invalid legacy shader option {}", setting);
            }
        }
        var legacy = snapshot;
        Minecraft.getInstance().execute(() -> {
            if (INSTANCE.closing || INSTANCE.schema == SCHEMA) return;
            INSTANCE.legacy = legacy;
            INSTANCE.migrate();
        });
    }

    private void load(Minecraft client) {
        var starting = ClientRendererParameters.snapshot();
        worker.execute(() -> {
            try {
                var result = Document.read(JsonParser.parseString(Files.readString(path)).getAsJsonObject());
                client.execute(() -> finishLoad(starting, result, true));
            } catch (NoSuchFileException absent) {
                client.execute(() -> finishLoad(starting, null, true));
            } catch (IOException | RuntimeException failure) {
                Veiled.LOGGER.warn("Could not read renderer preferences", failure);
                client.execute(() -> finishLoad(starting, null, false));
            }
        });
    }

    private void finishLoad(Snapshot starting, Document result, boolean canWrite) {
        if (closing || ClientRendererParameters.snapshot() != starting) return;

        loaded = true;
        writable = canWrite;
        if (result != null) {
            schema = result.schema();
            ClientRendererParameters.publish(result.snapshot());
        }
        if (schema == SCHEMA) legacy = null;
        migrate();
    }

    private void migrate() {
        if (!loaded || !writable || schema == SCHEMA || legacy == null) return;

        var migrated = new Document(ClientRendererParameters.snapshot(), schema).migrate(legacy);
        schema = migrated.schema();
        legacy = null;
        ClientRendererParameters.publish(migrated.snapshot());
        save(migrated.snapshot());
    }

    private synchronized void save(Snapshot snapshot) {
        schema = Math.max(1, schema);
        pending = new Document(snapshot, schema);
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

    private synchronized Document takePending() {
        var snapshot = pending;
        pending = null;
        if (snapshot == null) writing = false;
        return snapshot;
    }

    private void drain() {
        Document document;
        while ((document = takePending()) != null) {
            try {
                write(document);
                synchronized (this) {
                    writeFailure = null;
                    retryTicks = 0;
                }
            } catch (IOException | RuntimeException failure) {
                Veiled.LOGGER.warn("Could not save renderer preferences", failure);
                synchronized (this) {
                    if (pending == null) pending = document;
                    writeFailure = failure;
                    writing = false;
                }
                return;
            }
        }
    }

    private void write(Document preferences) throws IOException {
        Files.createDirectories(path.getParent());
        var temp = Files.createTempFile(path.getParent(), "renderer-preferences-", ".tmp");
        try {
            Files.writeString(temp, preferences.json() + "\n");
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
