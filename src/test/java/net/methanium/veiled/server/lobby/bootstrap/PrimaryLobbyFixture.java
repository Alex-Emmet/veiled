package net.methanium.veiled.server.lobby.bootstrap;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;
import net.minecraft.world.phys.Vec3;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

record PrimaryLobbyFixture(Path save, Path worlds, LobbyReleaseStore releases, SpatialArtifactPins pins) {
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
        JsonObject historicalDefaults;
        try (var input = PrimaryLobbyFixture.class.getResourceAsStream("/lobby/releases/format1-map9-tagged-prices.json")) {
            historicalDefaults = StrictJson.parse(input.readAllBytes()).getAsJsonObject("definition").getAsJsonObject("gameDefaults");
        }
        for (int revision = 1; revision <= 2; revision++) {
            String release = revision == 1 ? "first" : "second";
            Path authoring = directory.resolve(release).resolve("authoring");
            Path runtime = directory.resolve(release).resolve("runtime");
            write(authoring.resolve("region/editor-marker.mca"), "marker");
            write(runtime.resolve("region/r.0.0.mca"), release);
            templates.publish("lobby", revision, authoring, "minecraft:overworld");
            templates.matchVariants().publish("lobby", revision, runtime, "minecraft:overworld");
            var graph = new NavigationGraph(revision, NavigationGraph.STANDARD_PLAYER,
                List.of(new NavigationNode(0, new Vec3(.5, 1, .5))), List.of(List.of()), List.of());
            var grid = new AcousticGrid(-2, 2, 0, 3, -2, 2);
            var topology = new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid), List.of(), List.of())
                .requiringNavigation().requiringMatchTemplate();
            acoustics.navigationArtifacts().save("lobby", revision, graph);
            acoustics.save("lobby", revision, topology);
            var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "lobby", "Lobby", "lobby",
                new CircularPlayArea(0, 0, 2), new VerticalPlayBounds(-3, 4),
                new PositionRegion(.5, 1, .5, 0, 0, .1), List.of(), List.of(),
                GameConfigs.standard(), revision, null, null, revision, MapKind.LOBBY, SpatialMetadata.EMPTY);
            var snapshot = releases.previewSnapshot(release, map);
            var manifest = net.methanium.veiled.map.persistence.MapJson.create().toJsonTree(snapshot).getAsJsonObject();
            manifest.remove("inventory");
            manifest.add("artifacts", StrictJson.GSON.toJsonTree(snapshot.artifacts()));
            var legacyDefinition = manifest.getAsJsonObject("definition");
            legacyDefinition.addProperty("schemaVersion", MapDefinition.HISTORICAL_SCHEMA);
            legacyDefinition.add("gameDefaults", historicalDefaults);
            legacyDefinition.remove("paths");
            Path target = directory.resolve("releases").resolve(release + ".json");
            Files.createDirectories(target.getParent());
            Files.writeString(target, manifest.toString());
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
