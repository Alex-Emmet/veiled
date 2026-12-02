package net.methanium.veiled.client.editor;

import com.mojang.blaze3d.platform.InputConstants;
import de.maxhenkel.voicechat.voice.client.KeyEvents;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.methanium.veiled.client.editor.navigation.ClientPathSource;
import net.methanium.veiled.client.editor.navigation.PathEditorTool;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.client.screen.cartography.editor.MapEditorScreen;
import net.methanium.veiled.client.screen.cartography.editor.MapEditorTestAccess;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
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

            context.runOnClient(client -> MapEditorTools.send(new MapEditorAction.Place(EditorTarget.daySpawn())));
            context.waitFor(client -> ClientMapEditorState.view().daySpawn() != null);

            var first = Vec3.atBottomCenterOf(runway.get().above());
            var second = Vec3.atBottomCenterOf(runway.get().east(3).above());
            context.waitFor(client -> Math.abs(client.player.getY() - first.y()) < .001);
            context.runOnClient(client -> {
                ClientMapEditorState.overlay("day", false);
                faceFromFirstPerson(client, first);
            });
            capture(context, 0, 8);
            context.runOnClient(client -> rawKey(client, InputConstants.KEY_N));
            capture(context, 8, 12);
            waitForHint(context, "create_point");
            context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_LEFT));
            waitForSource(context, paths -> paths.points().size() == 1);
            capture(context, 12, 22);

            context.runOnClient(client -> lookAt(client, second));
            capture(context, 22, 32);
            waitForHint(context, "create_point");
            context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_LEFT));
            waitForSource(context, paths -> paths.points().size() == 2);
            capture(context, 32, 42);

            var points = context.computeOnClient(client -> source().points());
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
            waitForSource(context, paths -> paths.links().size() == 1);
            waitForHint(context, "select_point");
            capture(context, 64, 78);
            context.takeScreenshot("map-editor-path-link");

            context.runOnClient(client -> faceFromFirstPerson(client, handle(a)));
            waitForHint(context, "select_point");
            context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_LEFT));
            var destination = context.computeOnClient(client -> {
                var spawn = ClientMapEditorState.view().daySpawn();
                return new Vec3(spawn.x(), spawn.y() + .22, spawn.z());
            });
            context.runOnClient(client -> lookAt(client, destination));
            waitForHint(context, "connect_approach");
            capture(context, 78, 88);
            context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_LEFT));
            waitForSource(context, paths -> paths.destinationBindings().size() == 1);
            waitForHint(context, "inspect_explicit_destination");
            context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_RIGHT));
            context.waitFor(client -> client.gui.screen() != null
                && client.gui.screen().getTitle().getContents() instanceof TranslatableContents text
                && text.getKey().equals("screen.veiled.map_editor.path_binding.title"));
            context.runOnClient(client -> {
                pressEditorButton(client, "pick_point");
                lookAt(client, handle(b));
            });
            waitForHint(context, "pick_binding_point");
            context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_LEFT));
            context.waitFor(client -> button(client, "screen.veiled.map_editor.path_binding.add").active);
            context.runOnClient(client -> pressEditorButton(client, "pick_point"));
            context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_RIGHT));
            context.waitFor(client -> button(client, "screen.veiled.map_editor.path_binding.add").active);
            context.runOnClient(client -> pressEditorButton(client, "add"));
            waitForSource(context, paths -> paths.destinationBindings().getFirst().pointIds().containsAll(List.of(a.id(), b.id())));
            context.waitTick();
            context.runOnClient(client -> pressEditorButton(client, "remove"));
            waitForSource(context, paths -> paths.destinationBindings().getFirst().pointIds().equals(List.of(a.id())));
            var binding = context.computeOnClient(client -> source().destinationBindings().getFirst());
            context.waitTick();
            context.takeScreenshot("map-editor-path-exits");
            capture(context, 88, 102);

            var bound = binding.pointIds().contains(a.id()) ? a : b;
            context.runOnClient(client -> faceFromFirstPerson(client, handle(bound)));
            waitForHint(context, "select_point");
            context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_RIGHT));
            waitForSource(context, paths -> paths.points().size() == 1
                && paths.links().isEmpty());
            waitForSource(context, paths -> paths.destinationBindings().contains(binding)
                && ClientMapEditorState.view().issues().stream().anyMatch(issue -> issue.code().equals("map.paths.binding_missing_points")));
            capture(context, 102, 116);
            context.runOnClient(client -> MapEditorTools.send(new MapEditorAction.Undo()));
            waitForSource(context, paths -> paths.points().stream().anyMatch(point -> point.id().equals(bound.id()))
                && paths.links().size() == 1
                && paths.destinationBindings().contains(binding));
            openPathBindings(context);
            context.runOnClient(client -> pressEditorButton(client, "remove"));
            waitForSource(context, paths -> paths.destinationBindings().size() == 1
                && paths.destinationBindings().getFirst().pointIds().isEmpty()
                && ClientMapEditorState.view().issues().stream().anyMatch(issue -> issue.code().equals("map.paths.binding_empty")));
            context.waitTick();
            context.takeScreenshot("map-editor-path-broken-approach");
            context.runOnClient(client -> pressEditorButton(client, "use_automatic"));
            waitForSource(context, paths -> paths.destinationBindings().isEmpty());
            capture(context, 116, 126);

            moveAndSplit(context, runway.get(), a, b);
        } finally {
            context.runOnClient(client -> {
                voiceBinding.setKey(previousVoiceKey);
                KeyMapping.resetMapping();
            });
        }
    }

    private static void moveAndSplit(ClientGameTestContext context, BlockPos runway, PathPoint a, PathPoint b) {
        var original = context.computeOnClient(client -> source().links().getFirst());
        var moved = Vec3.atBottomCenterOf(runway.east().above());
        context.setScreen(MapEditorScreen::new);
        String move = "screen.veiled.map_editor.move_path_point";
        context.runOnClient(client -> revealButton(client, move));
        capture(context, 126, 136);
        context.runOnClient(client -> {
            pressButton(client, move);
            lookAt(client, handle(a));
        });
        waitForHint(context, "move_select");
        capture(context, 136, 148);
        context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_LEFT));
        context.runOnClient(client -> lookAt(client, moved));
        waitForHint(context, "move_place");
        capture(context, 148, 160);
        context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_LEFT));
        waitForSource(context, paths -> {
            var point = paths.requirePoint(a.id());
            return Math.abs(point.x() - moved.x()) < .05 && paths.links().equals(List.of(original));
        });
        capture(context, 160, 170);
        var afterMove = context.computeOnClient(client -> source());

        var insertion = Vec3.atBottomCenterOf(runway.east(2).above());
        context.setScreen(MapEditorScreen::new);
        String split = "screen.veiled.map_editor.split_path_link";
        context.runOnClient(client -> revealButton(client, split));
        capture(context, 170, 180);
        context.runOnClient(client -> {
            pressButton(client, split);
            lookAt(client, handle(afterMove.requirePoint(a.id())).lerp(handle(b), .5));
        });
        waitForHint(context, "split_select");
        capture(context, 180, 192);
        context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_LEFT));
        context.runOnClient(client -> lookAt(client, insertion));
        waitForHint(context, "split_place");
        capture(context, 192, 204);
        context.runOnClient(client -> mouse(client, InputConstants.MOUSE_BUTTON_LEFT));
        waitForSource(context, paths -> {
            return paths.points().size() == 3 && paths.links().size() == 2 && !paths.links().contains(original);
        });
        capture(context, 204, 214);
        var afterSplit = context.computeOnClient(client -> source());
        context.runOnClient(client -> MapEditorTools.send(new MapEditorAction.Undo()));
        waitForSource(context, paths -> paths.equals(afterMove));
        capture(context, 214, 224);
        context.runOnClient(client -> MapEditorTools.send(new MapEditorAction.Redo()));
        waitForSource(context, paths -> paths.equals(afterSplit));
        capture(context, 224, 234);
    }

    private static PathNetworkDefinition source() {
        return ClientPathSource.source(ClientMapEditorState.view());
    }

    private static void waitForSource(ClientGameTestContext context, java.util.function.Predicate<PathNetworkDefinition> ready) {
        context.waitFor(client -> {
            var paths = source();
            return paths != null && ready.test(paths);
        });
    }

    private static void openPathBindings(ClientGameTestContext context) {
        context.setScreen(MapEditorScreen::new);
        context.runOnClient(client -> pressEditorButton(client, "title"));
        context.waitTick();
    }

    private static void faceFromFirstPerson(Minecraft client, Vec3 position) {
        client.gui.setScreen(null);
        client.options.setCameraType(CameraType.FIRST_PERSON);
        lookAt(client, position);
    }

    private static void pressEditorButton(Minecraft client, String suffix) {
        pressButton(client, "screen.veiled.map_editor.path_binding." + suffix);
    }

    private static void pressButton(Minecraft client, String key) {
        var button = button(client, key);
        var click = new MouseButtonEvent(button.getX() + button.getWidth() / 2.0, button.getY() + button.getHeight() / 2.0,
            new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
        if (!button.active || !button.visible || !client.gui.screen().mouseClicked(click, false))
            throw new AssertionError("Could not click button " + key);
    }

    private static void revealButton(Minecraft client, String key) {
        var screen = client.gui.screen();
        while (!button(client, key).visible) {
            if (!screen.mouseScrolled(screen.width / 2.0, MapEditorTestAccess.contentTop(screen.width, screen.height) + 2, 0, -1))
                throw new AssertionError("Could not scroll to " + key);
        }
    }

    private static Button button(Minecraft client, String key) {
        return client.gui.screen().children().stream().filter(Button.class::isInstance).map(Button.class::cast)
            .filter(value -> value.getMessage().getContents() instanceof TranslatableContents text && text.getKey().equals(key))
            .findFirst().orElseThrow(() -> new AssertionError("Missing button " + key));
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
