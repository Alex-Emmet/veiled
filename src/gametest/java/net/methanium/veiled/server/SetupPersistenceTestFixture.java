package net.methanium.veiled.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.persistence.DedicatedWaitingConfigStore;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.MapDefinitionPublication;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository;

final class SetupPersistenceTestFixture {
    private SetupPersistenceTestFixture() {}

    static MapDefinition publishMap(GameManager manager, String id, String name, int slotCount, GameConfig defaults) {
        var origin = new PositionRegion(0, 80, 0, 0, 0, 1);
        var slots = Collections.nCopies(slotCount, new PlayerSlot(origin, origin));
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, name, id, new CircularPlayArea(0, 0, 3),
            new VerticalPlayBounds(70, 90), origin, slots, List.of(origin), defaults, 1, origin);

        var maps = manager.maps();
        var repository = maps.publications().orElseThrow();
        try {
            var source = maps.ensureWritableSource(map);
            var intent = new PublicationRepository.Intent(UUID.randomUUID(), UUID.randomUUID(), source,
                PublicationReceiptBinding.digest(map.id()), Optional.empty(), PublicationRepository.Policy.CURRENT_DRAFT,
                Map.of(PublicationRepository.ArtifactKind.MAP_DEFINITION, MapDefinitionPublication.compatibility(map)));
            repository.begin(intent);
            MapDefinitionPublication.install(repository, intent, map);
            var attempt = repository.publish(intent);
            if (!(attempt instanceof PublicationRepository.Confirmed confirmed)
                    || confirmed.outcome().state() != PublicationRepository.State.COMMITTED) {
                throw new AssertionError("Map fixture publication failed: " + attempt);
            }
            maps.installPersisted(new MapRepository.PersistedDefinition(map, false, intent.id(), source));
            await(manager, () -> {
                manager.configuration.publishPendingConfiguration(manager.server.getTickCount());
                return manager.configuration.mapWorldState(map) != WorldState.PENDING;
            });
            return map;
        } catch (IOException | SQLException failure) {
            throw new AssertionError("Could not publish map fixture " + map.id(), failure);
        }
    }

    record WaitingSnapshot(WaitingConfig config, byte[] main, byte[] previous) {
        static WaitingSnapshot capture(GameManager manager) throws IOException {
            var path = waitingPath();
            return new WaitingSnapshot(manager.configuration.waitingConfig(), readIfPresent(path), readIfPresent(previousPath(path)));
        }

        void restore(GameManager manager) throws IOException {
            await(manager, () -> !manager.configuration.saving());
            restoreSettled(manager);
        }

        void restoreSettled(GameManager manager) throws IOException {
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
