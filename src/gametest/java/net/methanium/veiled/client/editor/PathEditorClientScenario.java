package net.methanium.veiled.client.editor;

import com.mojang.blaze3d.platform.InputConstants;
import de.maxhenkel.voicechat.voice.client.KeyEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.editor.navigation.PathEditorTool;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
final class PathEditorClientScenario {
    private PathEditorClientScenario() {}

    static void run(ClientGameTestContext context) {
        var voiceBinding = KeyEvents.KEY_DISABLE;
        var previousVoiceKey = context.computeOnClient(client -> {
            var previous = KeyMappingHelper.getBoundKeyOf(voiceBinding);
            // Fabric restores the voice shortcut that Veiled unbinds at startup.
            voiceBinding.setKey(InputConstants.UNKNOWN);
            KeyMapping.resetMapping();
            return previous;
        });
        try (var world = context.worldBuilder().create()) {
            context.waitFor(client -> client.player != null);
            var operator = new net.methanium.veiled.fixtures.OperatorElevation();
            world.getServer().runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                operator.grant(server, player);
                ServerRuntime.get(server).mapOperations().createMapEditor(player,
                    "path_editor_" + UUID.randomUUID().toString().replace("-", ""), 8);
            });
            context.waitFor(client -> ClientMapEditorState.view() != null && client.level != null
                && client.level.dimension().identifier().toString().equals(ClientMapEditorState.view().levelId()));

            var runway = new AtomicReference<BlockPos>();
            world.getServer().runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                var stand = player.blockPosition();
                var floor = stand.offset(-1, -1, 4);
                runway.set(floor);
                player.level().setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
                for (int x = 0; x < 4; x++) {
                    var block = floor.east(x);
                    player.level().setBlockAndUpdate(block, Blocks.STONE.defaultBlockState());
                    player.level().setBlockAndUpdate(block.above(), Blocks.AIR.defaultBlockState());
                    player.level().setBlockAndUpdate(block.above(2), Blocks.AIR.defaultBlockState());
                }
                player.teleportTo(stand.getX() + .5, stand.getY(), stand.getZ() + .5);
            });

            var first = Vec3.atBottomCenterOf(runway.get().above());
            var second = Vec3.atBottomCenterOf(runway.get().east(3).above());
            context.waitFor(client -> Math.abs(client.player.getY() - first.y()) < .001);
            context.runOnClient(client -> {
                client.gui.setScreen(null);
                client.options.setCameraType(CameraType.FIRST_PERSON);
                ClientMapEditorState.overlay("day", false);
                lookAt(client, first);
            });
            capture(context, 0, 8);
            context.runOnClient(client -> rawKey(client, InputConstants.KEY_N));
            capture(context, 8, 12);
            waitForHint(context, "create_point");
            context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_LEFT));
            context.waitFor(client -> ClientMapEditorState.view().paths().points().size() == 1);
            capture(context, 12, 22);

            context.runOnClient(client -> lookAt(client, second));
            capture(context, 22, 32);
            waitForHint(context, "create_point");
            context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_LEFT));
            context.waitFor(client -> ClientMapEditorState.view().paths().points().size() == 2);
            capture(context, 32, 42);

            var points = context.computeOnClient(client -> ClientMapEditorState.view().paths().points());
            var a = points.stream().filter(point -> Math.abs(point.x() - first.x()) < .25).findFirst().orElseThrow();
            var b = points.stream().filter(point -> !point.id().equals(a.id())).findFirst().orElseThrow();
            context.runOnClient(client -> lookAt(client, handle(a)));
            waitForHint(context, "select_point");
            context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_LEFT));
            waitForHint(context, "cancel_selected");
            capture(context, 42, 52);

            context.runOnClient(client -> {
                client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                lookAt(client, handle(b));
            });
            waitForHint(context, "connect_point");
            capture(context, 52, 64);
            context.takeScreenshot("map-editor-path-preview");
            context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_LEFT));
            context.waitFor(client -> ClientMapEditorState.view().paths().links().size() == 1);
            waitForHint(context, "select_point");
            capture(context, 64, 78);
            context.takeScreenshot("map-editor-path-link");

            context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_RIGHT));
            context.waitFor(client -> ClientMapEditorState.view().paths().points().size() == 1
                && ClientMapEditorState.view().paths().links().isEmpty());
            capture(context, 78, 92);
            context.runOnClient(client -> {
                client.options.setCameraType(CameraType.FIRST_PERSON);
                MapEditorTools.send(new net.methanium.veiled.map.authoring.MapEditorAction.Undo());
            });
            context.waitFor(client -> ClientMapEditorState.view().paths().points().stream().anyMatch(point -> point.id().equals(b.id()))
                && ClientMapEditorState.view().paths().links().size() == 1);
        } finally {
            context.runOnClient(client -> {
                voiceBinding.setKey(previousVoiceKey);
                KeyMapping.resetMapping();
            });
        }
    }

    private static void capture(ClientGameTestContext context, int start, int end) {
        if (!Boolean.getBoolean("veiled.capturePathEditor")) return;
        for (int frame = start; frame < end; frame++) {
            context.waitTick();
            context.takeScreenshot("map-editor-path-frame-%04d".formatted(frame));
        }
    }

    private static void waitForHint(ClientGameTestContext context, String suffix) {
        context.waitTick();
        context.takeScreenshot("map-editor-path-hint-" + suffix);
        try {
            context.waitFor(client -> PathEditorTool.hint(client).getContents() instanceof TranslatableContents hint
                && hint.getKey().equals("hud.veiled.map_editor.paths." + suffix));
        } catch (AssertionError timedOut) {
            String actual = context.computeOnClient(client -> PathEditorTool.hint(client).getString());
            throw new AssertionError("Expected path hint " + suffix + ", got " + actual, timedOut);
        }
    }

    private static Vec3 handle(PathPoint point) {
        return new Vec3(point.x(), point.y() + .12, point.z());
    }

    private static void lookAt(Minecraft client, Vec3 position) {
        var delta = position.subtract(client.player.getEyePosition());
        client.player.setYRot((float) Math.toDegrees(Math.atan2(-delta.x(), delta.z())));
        client.player.setXRot((float) -Math.toDegrees(Math.atan2(delta.y(), delta.horizontalDistance())));
    }

    private static void rawKey(Minecraft client, int scancode) {
        long window = client.getWindow().handle();
        var event = new KeyEvent(scancode, 0, 0);
        client.keyboardHandler.keyPress(window, 1, event);
        client.keyboardHandler.keyPress(window, 0, event);
    }

    private static void mouse(Minecraft client, int button) {
        long window = client.getWindow().handle();
        var info = new MouseButtonInfo(button, 0);
        client.mouseHandler.onButton(window, info, 1);
        client.mouseHandler.onButton(window, info, 0);
    }
}
