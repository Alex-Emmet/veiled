package net.methanium.veiled.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.persistence.DedicatedWaitingConfigStore;

final class SetupPersistenceTestFixture {
    private SetupPersistenceTestFixture() {}

    record WaitingSnapshot(WaitingConfig config, byte[] main, byte[] previous) {
        static WaitingSnapshot capture(GameManager manager) throws IOException {
            var path = waitingPath();
            return new WaitingSnapshot(manager.configuration.waitingConfig(), readIfPresent(path), readIfPresent(previousPath(path)));
        }

        void restore(GameManager manager) throws IOException {
            await(manager, () -> !manager.configuration.saving());
            var path = waitingPath();
            restoreFile(path, main);
            restoreFile(previousPath(path), previous);
            manager.configuration.restoreWaitingConfigForTest(config, new DedicatedWaitingConfigStore(path).open());
        }

        void restoreAndDeleteMaps(GameManager manager, String... mapIds) throws IOException {
            restore(manager);
            for (String id : mapIds) manager.maps().delete(id);
        }

        private static byte[] readIfPresent(Path path) throws IOException {
            return Files.exists(path) ? Files.readAllBytes(path) : null;
        }

        private static void restoreFile(Path path, byte[] bytes) throws IOException {
            if (bytes == null) Files.deleteIfExists(path);
            else Files.write(path, bytes);
        }

        private static Path previousPath(Path path) {
            return path.resolveSibling(path.getFileName() + ".previous");
        }
    }

    static Path waitingPath() {
        return FabricLoader.getInstance().getConfigDir().resolve("veiled/waiting.json");
    }

    static WaitingConfig persistedWaiting() throws IOException {
        return new DedicatedWaitingConfigStore(waitingPath()).open().orElseThrow().value().config();
    }

    static void await(GameManager manager, BooleanSupplier complete) {
        manager.server.managedBlock(() -> {
            manager.configuration.tickPersistence();
            if (manager.hostedMaps != null) manager.hostedMaps.tickPersistence();
            return complete.getAsBoolean();
        });
    }
}
