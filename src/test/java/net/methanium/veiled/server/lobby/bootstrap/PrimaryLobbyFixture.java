package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCodec;
import net.methanium.veiled.server.lobby.codec.LobbyReleaseContentCodec;
import net.methanium.veiled.hosting.catalogue.release.LobbyContentRequirements;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.infrastructure.navigation.direction.DirectionFile;
import net.methanium.veiled.server.lobby.PrimaryLobbyHostContract;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationFixtures;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

record PrimaryLobbyFixture(Path save, Path worlds, LobbyReleaseStore releases, SpatialArtifactPins pins) {
    static final PrimaryLobbyHostContract HOST = new PrimaryLobbyHostContract("minecraft263-primary-overworld-v1",
        new MapCompatibility("26.3", MapDefinition.CURRENT_SCHEMA, AcousticTopologyCodec.FORMAT_VERSION, DirectionFile.FORMAT_VERSION,
            DirectionFile.MOVEMENT_PROFILE, "build", "registries", List.of("minecraft:overworld")), "minecraft:overworld", -64, 384);

    static PrimaryLobbyFixture enrolled(Path directory) throws IOException {
        var fixture = create(directory);
        PrimaryLobbyOwnership.enrollOffline(fixture.save(), fixture.save());
        return fixture;
    }

    static PrimaryLobbyFixture create(Path directory) throws IOException {
        Path save = Files.createDirectory(directory.resolve("save"));
        write(save.resolve("region/original.mca"), "original");
        write(save.resolve("entities/original.dat"), "entity");
        write(save.resolve("playerdata/player.dat"), "player");
        Path worlds = directory.resolve("worlds");
        var templates = new WorldTemplateStore(worlds.resolve("templates"));
        var acoustics = new AcousticArtifactStore(worlds.resolve("acoustics"));
        var pins = new SpatialArtifactPins();
        var releases = new LobbyReleaseStore(directory.resolve("releases"), worlds, templates, acoustics, pins);
        for (int revision = 1; revision <= 2; revision++) {
            String release = revision == 1 ? "first" : "second";
            Path authoring = directory.resolve(release).resolve("authoring");
            Path runtime = directory.resolve(release).resolve("runtime");
            write(authoring.resolve("region/editor-marker.mca"), "marker");
            write(runtime.resolve("region/r.0.0.mca"), release);
            templates.publish("lobby", revision, authoring, "minecraft:overworld");
            templates.matchVariants().publish("lobby", revision, runtime, "minecraft:overworld");
            var grid = new AcousticGrid(-2, 2, 0, 3, -2, 2);
            var topology = new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid), List.of(), List.of())
                .requiringNavigation().requiringMatchTemplate();
            acoustics.save("lobby", revision, topology);
            var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "lobby", "Lobby", "lobby",
                new CircularPlayArea(0, 0, 2), new VerticalPlayBounds(-3, 4),
                new PositionRegion(.5, 1, .5, 0, 0, .1), List.of(), List.of(),
                GameConfigs.standard(), revision, null, null, revision, MapKind.LOBBY, SpatialMetadata.EMPTY);
            acoustics.navigationArtifacts().save("lobby", revision, NavigationFixtures.stage(acoustics.navigationArtifacts(), map));
            var snapshot = releases.previewSnapshot(release, map);
            var sealed = new LobbyRelease(release, LobbyRelease.BOUND_PATH_SOURCE_FORMAT, DirectionFile.MOVEMENT_PROFILE, map, snapshot.artifacts(),
                HOST.mapCompatibility(), HOST.adapterContract(), new LobbyContentRequirements(LobbyContentRequirements.SCHEMA, List.of(), List.of(),
                    "acoustic-test-v1", DirectionFile.SEMANTICS));
            Path target = directory.resolve("releases").resolve(release + ".json");
            Files.createDirectories(target.getParent());
            Files.write(target, LobbyReleaseContentCodec.write(sealed));
        }
        return open(directory);
    }

    static PrimaryLobbyFixture open(Path directory) {
        Path worlds = directory.resolve("worlds");
        var pins = new SpatialArtifactPins();
        var releases = new LobbyReleaseStore(directory.resolve("releases"), worlds,
            WorldTemplateStore.readOnly(worlds.resolve("templates")),
            AcousticArtifactStore.readOnly(worlds.resolve("acoustics")), pins);
        return new PrimaryLobbyFixture(directory.resolve("save"), worlds, releases, pins);
    }

    PrimaryLobbyReceipt installFirst() throws IOException {
        try (var installer = installer()) {
            return installer.install("first").receipt();
        }
    }

    void interruptFirstInstall(String checkpoint) throws IOException {
        try (var installer = interruptedAt(checkpoint)) {
            assertEquals(checkpoint, assertThrows(IOException.class, () -> installer.install("first")).getMessage());
        }
    }

    PrimaryLobbyInstaller interruptedAt(String checkpoint) {
        return installer(name -> {
            if (name.equals(checkpoint)) throw new IOException(checkpoint);
        });
    }

    PrimaryLobbyInstaller installer() {
        return installer(name -> {});
    }

    PrimaryLobbyInstaller installer(PrimaryLobbyInstaller.Checkpoint checkpoint) {
        return new PrimaryLobbyInstaller(save, releases, worlds, pins, checkpoint);
    }

    private static void write(Path path, String text) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, text);
    }

}
