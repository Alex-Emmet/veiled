package net.methanium.veiled.fixtures;

import java.util.UUID;
import java.util.function.BiConsumer;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.navigation.ClientPathSource;
import net.methanium.veiled.client.editor.navigation.PathEditorTool;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

@SuppressWarnings("UnstableApiUsage")
public final class PathEditorClientFixtures {
    public static void createMapEditor(TestServerContext server, String map, double radius) {
        runAsOperator(server, (minecraft, player) -> ServerRuntime.get(minecraft).mapOperations().createMapEditor(player, map, radius));
    }

    public static void runAsOperator(TestServerContext server, BiConsumer<MinecraftServer, ServerPlayer> action) {
        server.runOnServer(minecraft -> {
            var player = minecraft.getPlayerList().getPlayers().getFirst();
            new OperatorElevation().grant(minecraft, player);
            action.accept(minecraft, player);
        });
    }

    public static void saveDraftAndExit(ClientGameTestContext test, TestServerContext server, int timeout) {
        var saved = server.computeOnServer(minecraft -> ServerRuntime.get(minecraft).mapOperations()
            .saveDraftAndExitMapEditor(minecraft.getPlayerList().getPlayers().getFirst()));
        test.waitFor(client -> saved.isDone(), timeout);
        saved.join();
    }

    public static void connectForward(ClientGameTestContext test, UUID first, UUID second, int timeout) {
        var link = UUID.randomUUID();
        test.runOnClient(client -> PathEditorTool.submit(
            new MapEditorAction.ConnectPathPoints(link, first, second, PathLink.Direction.FORWARD)));
        test.waitFor(client -> {
            var source = ClientPathSource.source(ClientMapEditorState.view());
            return source != null && source.links().stream().anyMatch(row -> row.id().equals(link)) && !PathEditorTool.editPending();
        }, timeout);
    }

    private PathEditorClientFixtures() {}
}
