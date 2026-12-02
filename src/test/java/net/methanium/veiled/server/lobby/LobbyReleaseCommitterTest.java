package net.methanium.veiled.server.lobby;

import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.persistence.DurableWriteResult;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.server.lobby.content.HostContentSnapshot;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.StringTag;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class LobbyReleaseCommitterTest {
    @TempDir Path root;
    private LobbyReleaseStore store;
    private SpatialArtifactPins pins;
    private LobbyReleaseCodec.Document candidate;
    private Path target;
    private PrimaryLobbyHostContract host;
    private HostContentSnapshot content;

    @BeforeEach void createPublication() throws IOException {
        net.minecraft.SharedConstants.tryDetectVersion();
        var world = root.resolve("worlds");
        var templates = new WorldTemplateStore(world.resolve("templates"));
        var acoustics = new AcousticArtifactStore(world.resolve("acoustics"));
        var source = Files.createDirectory(root.resolve("terrain"));
        Files.createDirectory(source.resolve("region"));
        Path region = source.resolve("region/r.0.0.mca");
        writeTestRegion(region, false);
        templates.publish("lobby", 1, source, "minecraft:overworld");
        writeTestRegion(region, true);
        templates.matchVariants().publish("lobby", 1, source, "minecraft:overworld");
        var spawn = new PositionRegion(.5, 1, .5, 0, 0, .1);
        var node = new NavigationNode(0, new Vec3(spawn.x(), spawn.y(), spawn.z()));
        var graph = new NavigationGraph(1, NavigationGraph.STANDARD_PLAYER, List.of(node), List.of(List.of()), List.of());
        var grid = new AcousticGrid(-2, 2, 0, 3, -2, 2);
        var rooms = NightRoomIndexBuilder.buildAll(grid);
        var topology = new AcousticTopology(grid, rooms, List.of(), List.of())
            .requiringNavigation().requiringMatchTemplate();
        acoustics.navigationArtifacts().save("lobby", 1, graph);
        acoustics.save("lobby", 1, topology);

        var definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "lobby", "Lobby", "lobby",
            new CircularPlayArea(0, 0, 2), new VerticalPlayBounds(-3, 4), spawn,
            List.of(), List.of(), GameConfigs.standard(), 1, null, null, 1, MapKind.LOBBY, SpatialMetadata.EMPTY);
        Path releases = Files.createDirectory(root.resolve("releases"));
        pins = new SpatialArtifactPins();
        store = new LobbyReleaseStore(releases, world, templates, acoustics, pins);
        target = store.path("first");
        var compatibility = new net.methanium.veiled.hosting.catalogue.release.MapCompatibility(
            net.minecraft.SharedConstants.getCurrentVersion().name(), MapDefinition.CURRENT_SCHEMA,
            net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCodec.FORMAT_VERSION,
            net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactCodec.FORMAT_VERSION,
            NavigationGraph.STANDARD_PLAYER, "test-build", "test-content-profile", List.of("minecraft:overworld"));
        host = new PrimaryLobbyHostContract("minecraft263-primary-overworld-v1", compatibility, "minecraft:overworld", -64, 384);
        var fluid = new HostContentSnapshot.EntryKey("fluid", "minecraft:water");
        var definitions = Map.of(
            new HostContentSnapshot.EntryKey("block", "minecraft:stone"), content(),
            new HostContentSnapshot.EntryKey("block", "minecraft:oak_fence"), new HostContentSnapshot.Definition(
                "2".repeat(64), "", Set.of(), new HostContentSnapshot.BlockStates(Map.of("waterlogged", "false"),
                    Map.of("waterlogged", Set.of("false", "true")), Map.of(Map.of("waterlogged", "true"), fluid))),
            new HostContentSnapshot.EntryKey("block_entity_type", "minecraft:beehive"), content(),
            new HostContentSnapshot.EntryKey("data_component_type", "minecraft:custom_name"), content(),
            new HostContentSnapshot.EntryKey("entity_type", "minecraft:bee"), content(),
            new HostContentSnapshot.EntryKey("entity_type", "minecraft:item"), content(),
            new HostContentSnapshot.EntryKey("item", "minecraft:paper"), content(),
            new HostContentSnapshot.EntryKey("worldgen/biome", "minecraft:plains"), content(),
            fluid, content());
        content = new HostContentSnapshot(definitions, Map.of(), Map.of(),
            "acoustic-test-v1", net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactCodec.SEMANTICS);
        candidate = store.seals().prepare("first", definition, host, content);
    }

    @Test void stagesPagedInventoryWithoutChangingTheHistoricalSealIdentity() throws IOException {
        byte[] historical = candidate.bytes();
        var staging = Files.createDirectory(root.resolve("paged-staging"));
        var inventory = store.stagePagedInventory(candidate, staging, new IoCancellation());
        assertEquals(candidate.release().artifacts().size(), inventory.entries());
        assertTrue(Files.isRegularFile(staging.resolve(inventory.locator())));
        assertArrayEquals(historical, candidate.bytes());
        assertFalse(Files.exists(target));
        assertFalse(pins.activelyPinned(candidate.identity().templateId(), candidate.identity().artifactRevision()));
        assertEquals(LobbyRelease.BOUND_PATH_SOURCE_FORMAT, candidate.release().format());
    }

    private static HostContentSnapshot.Definition content() {
        return new HostContentSnapshot.Definition("1".repeat(64), "", Set.of());
    }

    private static void writeTestRegion(Path file, boolean runtime) throws IOException {
        var blocks = new ListTag();
        if (runtime) {
            var fence = new CompoundTag();
            fence.putString("id", "minecraft:oak_fence");
            var properties = new CompoundTag();
            properties.putString("waterlogged", "true");
            fence.put("properties", properties);
            blocks.add(fence);
        } else {
            blocks.add(StringTag.valueOf("minecraft:stone"));
        }
        var blockStates = new CompoundTag();
        blockStates.put("palette", blocks);
        var section = new CompoundTag();
        section.put("block_states", blockStates);
        var sections = new ListTag();
        sections.add(section);
        var chunk = NbtUtils.addCurrentDataVersion(new CompoundTag());
        chunk.put("sections", sections);
        if (runtime) {
            var item = new CompoundTag();
            item.putString("id", "minecraft:paper");
            var components = new CompoundTag();
            components.putString("minecraft:custom_name", "Lobby leaflet");
            item.put("components", components);
            var holder = new CompoundTag();
            holder.putString("id", "minecraft:item");
            holder.put("Item", item);
            var entities = new ListTag();
            entities.add(holder);
            chunk.put("entities", entities);
            var bee = new CompoundTag();
            bee.putString("id", "minecraft:bee");
            var occupant = new CompoundTag();
            occupant.put("entity_data", bee);
            var bees = new ListTag();
            bees.add(occupant);
            var beehive = new CompoundTag();
            beehive.putString("id", "minecraft:beehive");
            beehive.put("bees", bees);
            var blockEntities = new ListTag();
            blockEntities.add(beehive);
            chunk.put("block_entities", blockEntities);
        }

        var raw = new java.io.ByteArrayOutputStream();
        try (var output = new java.io.DataOutputStream(raw)) {
            NbtIo.write(chunk, output);
        }
        int sector = 4096;
        var region = java.nio.ByteBuffer.allocate(sector * 3);
        region.putInt((2 << 8) | 1);
        region.position(sector * 2);
        region.putInt(raw.size() + 1).put((byte) 3).put(raw.toByteArray());
        Files.write(file, region.array());
    }

    @Test void sealingUsesDeploymentScannerAdmission() {
        String property = "veiled.package.maximumFiles";
        String previous = System.getProperty(property);
        try {
            System.setProperty(property, "1");
            var failure = assertThrows(IOException.class,
                () -> store.seals().prepare("limited", candidate.release().definition(), host, content));
            assertTrue(failure.getMessage().contains("Lobby storage file limit"));
        } finally {
            if (previous == null) System.clearProperty(property);
            else System.setProperty(property, previous);
        }
    }

    @Test void productionSealingPersistsOnlyLobbyMetadataAndUsedContent() throws IOException {
        assertInstanceOf(DurableWriteResult.Committed.class, store.seals().publish(UUID.randomUUID(), candidate));
        var persisted = store.readDocument("first");
        assertEquals(LobbyRelease.BOUND_PATH_SOURCE_FORMAT, persisted.release().format());
        assertEquals(host.mapCompatibility(), persisted.release().compatibility());
        assertEquals(host.adapterContract(), persisted.release().primaryAdapterPolicy());
        var recorded = persisted.release().contentRequirements().registryEntries().stream().map(entry -> entry.id()).toList();
        assertEquals(List.of("minecraft:oak_fence", "minecraft:stone", "minecraft:beehive", "minecraft:custom_name",
            "minecraft:bee", "minecraft:item", "minecraft:water", "minecraft:paper", "minecraft:plains"), recorded);
        assertFalse(net.methanium.veiled.hosting.catalogue.json.StrictJson.parse(persisted.bytes())
            .getAsJsonObject("definition").has("gameDefaults"));

        var unusedModChanged = new HostContentSnapshot(content.definitions(), Map.of("unused", "version:2"), Map.of(),
            content.acousticSemantics(), content.navigationSemantics());
        assertDoesNotThrow(() -> PrimaryLobbyCompatibility.require(host, unusedModChanged, persisted.release(), "minecraft:overworld"));
        var missingUsedEntry = new HostContentSnapshot(Map.of(), Map.of(), Map.of(),
            content.acousticSemantics(), content.navigationSemantics());
        assertThrows(PrimaryLobbyCompatibility.Rejected.class,
            () -> PrimaryLobbyCompatibility.require(host, missingUsedEntry, persisted.release(), "minecraft:overworld"));
    }

    @Test void aPostLinkFailureCanBeReconciledAsCommitted() throws IOException {
        var committer = new LobbyReleaseCommitter(store, new LobbyReleaseCommitter.FileOperations() {
            @Override public void linkNoReplace(Path staged, Path target) throws IOException {
                LobbyReleaseCommitter.FileOperations.super.linkNoReplace(staged, target);
                throw new IOException("Injected failure after link");
            }
        });
        assertInstanceOf(DurableWriteResult.Committed.class, committer.seal(committer.prepare(UUID.randomUUID(), candidate)));
        assertEquals(candidate.identity(), store.readDocument("first").identity());
    }

    @Test void aFailedDirectoryBarrierRetainsTheAcceptedAttempt() throws IOException {
        var files = new LobbyReleaseCommitter.FileOperations() {
            private boolean blocked = true;
            @Override public void forceDirectory(Path directory) throws IOException {
                if (blocked) throw new IOException("Injected directory barrier failure");
                DurableFiles.forceDirectory(directory);
            }
        };
        var committer = new LobbyReleaseCommitter(store, files);
        var attempt = committer.prepare(UUID.randomUUID(), candidate);
        var failure = assertInstanceOf(DurableWriteResult.Unresolved.class, committer.seal(attempt));
        assertEquals(attempt.identity(), failure.attempt());
        assertTrue(Files.exists(target));

        files.blocked = false;
        assertInstanceOf(DurableWriteResult.Committed.class, committer.reconcile(attempt, null));
    }

    @Test void equivalentContentKeepsTheOriginalRawDigest() throws IOException {
        var original = "\n " + new String(candidate.bytes(), java.nio.charset.StandardCharsets.UTF_8);
        Files.writeString(target, original);
        var identity = store.readDocument("first").identity();
        var committer = new LobbyReleaseCommitter(store, new LobbyReleaseCommitter.FileOperations() {});
        assertInstanceOf(DurableWriteResult.Committed.class, committer.seal(committer.prepare(UUID.randomUUID(), candidate)));
        assertEquals(identity, store.readDocument("first").identity());
        assertEquals(original, Files.readString(target));
    }

    @Test void aRetiredManifestReservesItsReleaseId() throws IOException {
        assertArchivedIdReserved(false);
    }

    @Test void aQuarantinedManifestReservesItsReleaseId() throws IOException {
        assertArchivedIdReserved(true);
    }

    private void assertArchivedIdReserved(boolean raw) throws IOException {
        var document = candidate;
        var live = store.path(document.release().releaseId());
        Path archive = raw
            ? live.getParent().resolve("manifest-recovery").resolve(UUID.randomUUID().toString()).resolve("manifest")
            : live.getParent().resolve("retired").resolve(document.identity().releaseManifestSha256());
        Files.createDirectories(archive);
        Files.write(archive.resolve(live.getFileName()), document.bytes());

        var committer = new LobbyReleaseCommitter(store, new LobbyReleaseCommitter.FileOperations() {});
        assertThrows(IOException.class, () -> committer.prepare(UUID.randomUUID(), document));
        assertFalse(Files.exists(live));
    }

    @Test void rebuildingAKnownInventoryPreservesOtherRetentionOwners() throws Exception {
        Files.write(target, candidate.bytes());
        Path damaged = target.resolveSibling("damaged.json");
        Files.writeString(damaged, "damaged");
        var inventory = store.inventory();
        var first = inventory.rebuild(new IoCancellation());
        assertFalse(first.complete());
        assertTrue(first.entries().stream().anyMatch(entry -> candidate.identity().equals(entry.identity())));
        assertTrue(pins.pinned("unknown", 1));

        pins.unreadable("installer");
        try (var active = pins.pin("runtime", 2)) {
            Files.delete(damaged);
            assertTrue(inventory.rebuild(new IoCancellation()).complete());
            assertTrue(pins.pinned("unknown", 1));
            pins.retain("installer", java.util.Set.of(), true);
            assertFalse(pins.pinned("unknown", 1));
            assertTrue(pins.pinned("runtime", 2));
            assertTrue(pins.pinned("lobby", 1));
        }
        assertFalse(pins.pinned("runtime", 2));
    }

    @Test void anInterruptedLegacyRetirementKeepsItsSourcePinnedAfterReopening() throws IOException {
        verifyRetirementRecovery(false);
    }

    @Test void anInterruptedVersionedRetirementKeepsItsSourcePinnedAfterReopening() throws IOException {
        verifyRetirementRecovery(true);
    }

    private void verifyRetirementRecovery(boolean enveloped) throws IOException {
        var identity = candidate.identity();
        var operation = UUID.randomUUID();
        Path releases = target.getParent();
        Path retired = Files.createDirectories(releases.resolve("retired").resolve(identity.releaseManifestSha256()))
            .resolve(target.getFileName());
        var intent = new com.google.gson.JsonObject();
        var json = net.methanium.veiled.hosting.catalogue.json.StrictJson.GSON;
        intent.addProperty("operationId", operation.toString());
        intent.add("identity", json.toJsonTree(identity));
        var document = enveloped ? net.methanium.veiled.infrastructure.persistence.VersionedJsonEnvelope.wrap(
            "veiled-lobby-release-retirement", intent) : intent;
        Files.writeString(releases.resolve(".retirement.pending"), json.toJson(document));
        Files.write(retired, candidate.bytes());

        var reopened = new LobbyReleaseStore(releases, root.resolve("worlds"), null, null, pins);
        assertEquals(operation, reopened.inventory().unresolvedOperation().orElseThrow());
        assertTrue(pins.pinned("lobby", 1));
        assertInstanceOf(DurableWriteResult.Committed.class, reopened.writeLocked(() -> reopened.inventory().reconcile(operation, null)));
        assertFalse(pins.pinned("lobby", 1));
        assertArrayEquals(candidate.bytes(), Files.readAllBytes(retired));
    }
}
