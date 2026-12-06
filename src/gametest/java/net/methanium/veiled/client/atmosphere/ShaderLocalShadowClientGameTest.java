package net.methanium.veiled.client.atmosphere;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gl.image.GlImage;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.methanium.veiled.client.atmosphere.scene.IrisOpticalScene;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.lwjgl.opengl.GL45C;

@SuppressWarnings("UnstableApiUsage")
public final class ShaderLocalShadowClientGameTest implements FabricClientGameTest {
    public static boolean deferPositiveTiles;

    private static final List<BlockPos> TORCHES = List.of(
        new BlockPos(6, 101, 4), new BlockPos(11, 101, 3), new BlockPos(2, 101, 7), new BlockPos(9, 102, 9));
    private static final List<BlockPos> GRASS = List.of(
        new BlockPos(4, 101, 3), new BlockPos(7, 101, 2), new BlockPos(8, 101, 5), new BlockPos(3, 101, 5),
        new BlockPos(12, 101, 5), new BlockPos(6, 102, 10), new BlockPos(11, 102, 8), new BlockPos(1, 101, 2));
    private static final BlockPos CAMERA = new BlockPos(6, 104, -4);
    private static final BlockPos DISTANT_RECEIVER = new BlockPos(6, 106, 27);
    private static final BlockPos DISTANT_LIGHT = new BlockPos(7, 106, 24);
    private static final int SETTLE_FRAMES = 16;
    private static final List<Map<String, String>> SETTINGS = List.of(
        Map.of("LPV_SIZE", "32"), Map.of("LPV_SIZE", "64"), Map.of("LPV_SIZE", "80"));

    @Override public void runTest(ClientGameTestContext test) {
        var options = ShaderOpticsClientGameTest.configureShader(test, "local-shadows");
        ShaderOpticsClientGameTest.inSingleplayerShaderWorld(test, ShaderLocalShadowClientGameTest::makeField, world -> {
            test.waitFor(client -> client.level.getBlockState(GRASS.getLast()).is(Blocks.SHORT_DRY_GRASS), 600);
            checkPartialPublication(test, world, options);
            var fallbacks = new ArrayList<String>();
            for (var setting : SETTINGS) {
                int size = Integer.parseInt(setting.get("LPV_SIZE"));
                for (int count : new int[] {1, 2, 4}) {
                    world.runOnServer(server -> {
                        var level = server.getPlayerList().getPlayers().getFirst().level();
                        for (int i = 0; i < TORCHES.size(); i++) {
                            level.setBlockAndUpdate(TORCHES.get(i), (i < count ? Blocks.TORCH : Blocks.AIR).defaultBlockState());
                        }
                    });
                    test.waitFor(client -> client.level.getBlockState(TORCHES.get(count - 1)).is(Blocks.TORCH)
                        && (count == TORCHES.size() || client.level.getBlockState(TORCHES.get(count)).isAir()), 600);
                    for (String debug : new String[] {"0", "26"}) {
                        var checks = new Properties();
                        checks.putAll(options);
                        checks.putAll(setting);
                        configureDebug(test, checks, debug);
                        ShaderOpticsClientGameTest.awaitTerrain(test, volume(size));
                        test.waitFor(client -> client.levelRenderer.hasRenderedAllSections(), 600);
                        ShaderOpticsClientGameTest.awaitRenderedFrames(test, SETTLE_FRAMES);
                        String name = "local-shadows-lpv" + size + "-" + count + "-debug-" + debug;
                        test.takeScreenshot(name);
                        if (debug.equals("26")) {
                            var status = ShaderOpticsClientGameTest.readLinearCenter(test);
                            if (!(status.get(0) < 0.2f && status.get(1) > 0.7f && status.get(2) < 0.3f)) {
                                fallbacks.add(name + ": " + status);
                            }
                        }
                        String coverage = test.computeOnClient(client -> IrisOpticalScene.localCoverageReport());
                        ShaderFixtureCapture.write(test, name, checks, Map.of("torches", TORCHES.subList(0, count).stream()
                            .map(BlockPos::toShortString).toList(), "opticalCoverage", coverage));
                        if (debug.equals("0") && Boolean.getBoolean("veiled.shader.timings")) {
                            // Five sample intervals let the fourth GPU query finish before the next reload.
                            ShaderOpticsClientGameTest.awaitRenderedFrames(test, 150);
                        }
                    }
                }
            }
            if (!fallbacks.isEmpty()) throw new AssertionError("Centre floor receivers fell back from traced light: " + fallbacks);
            checkWiderCoverage(test, world, options);
        });
    }

    private static void checkPartialPublication(ClientGameTestContext test, TestServerContext world, Properties options) {
        var checks = new Properties();
        checks.putAll(options);
        int volumeSize = 64;
        checks.setProperty("LPV_SIZE", Integer.toString(volumeSize));
        checks.setProperty("VEILED_TAA", "false");
        checks.setProperty("VEILED_WIDE_LOCAL_LIGHTS", "false");
        configureDebug(test, checks, "26");

        var unchanged = new BlockPos(-8, 100, -1);
        var changed = new BlockPos(18, 100, -1);
        world.runOnServer(server -> server.getPlayerList().getPlayers().getFirst().level()
            .setBlockAndUpdate(changed, Blocks.GLOWSTONE.defaultBlockState()));
        test.waitFor(client -> client.level.getBlockState(changed).is(Blocks.GLOWSTONE)
            && client.level.getBrightness(LightLayer.BLOCK, changed) == 15
            && IrisOpticalScene.terrainPublished(client.level, unchanged, changed), 600);
        ShaderOpticsClientGameTest.awaitTerrain(test, volume(volumeSize));
        var before = validity(test, unchanged, changed);
        if (before.words().stream().anyMatch(word -> (word & RendererContract.SCENE_PRESENT) == 0)
                || blockLight(before.words().getLast()) != 15) {
            throw new AssertionError("Expected two uploaded cells before changing the terrain: " + before);
        }

        test.runOnClient(client -> deferPositiveTiles = true);
        try {
            world.runOnServer(server -> server.getPlayerList().getPlayers().getFirst().level()
                .setBlockAndUpdate(changed, Blocks.SAND.defaultBlockState()));
            test.waitFor(client -> {
                var frame = IrisOpticalScene.lastPrimaryPublication(client.level);
                return frame != null && frame.transferDeferred() && client.level.getBlockState(changed).is(Blocks.SAND)
                    && IrisOpticalScene.terrainPublished(client.level, unchanged)
                    && !IrisOpticalScene.terrainPublished(client.level, changed);
            }, 600);
            var during = validity(test, unchanged, changed);
            if ((during.words().getFirst() & RendererContract.SCENE_PRESENT) == 0 || during.words().getLast() != 0) {
                throw new AssertionError("Deferred upload kept changed data or cleared an unaffected slot: " + during);
            }
            var accepted = receiverStatus(test, world, unchanged);
            var unknown = receiverStatus(test, world, changed);
            if (!(accepted.get(0) < 0.2f && accepted.get(1) > 0.7f && accepted.get(2) < 0.3f)
                    || !(unknown.get(0) < 0.2f && unknown.get(1) < 0.7f && unknown.get(2) > 0.9f)) {
                throw new AssertionError("Deferred receiver validity changed outside the cleared slot: "
                    + Map.of("unchanged", accepted, "changed", unknown));
            }
            ShaderFixtureCapture.write(test, "local-shadow-deferred-terrain", checks, Map.of(
                "beforeValidity", before, "deferredValidity", during,
                "unchangedStatusRgb", accepted, "changedStatusRgb", unknown));
        } finally {
            test.runOnClient(client -> deferPositiveTiles = false);
        }
        test.waitFor(client -> client.level.getBrightness(LightLayer.BLOCK, changed) == 0, 600);
        ShaderOpticsClientGameTest.awaitTerrain(test, unchanged, changed);
        var after = validity(test, changed);
        int word = after.words().getFirst();
        if ((word & RendererContract.SCENE_PRESENT) == 0 || blockLight(word) != 0) {
            throw new AssertionError("Changed cell retained stale light after releasing the transfer budget: " + after);
        }

        int size = after.size();
        var wrapped = changed.offset(-size, 0, 0);
        moveCamera(world, -size);
        world.runOnServer(server -> server.getPlayerList().getPlayers().getFirst().level()
            .setBlockAndUpdate(wrapped, Blocks.AIR.defaultBlockState()));
        test.waitFor(client -> client.player.getX() < 0 && client.level.getBlockState(wrapped).isAir()
            && IrisOpticalScene.terrainPublished(client.level, wrapped), 600);
        var replacement = validity(test, wrapped);
        int empty = RendererContract.SCENE_PRESENT | RendererContract.SCENE_EMPTY;
        if ((word & RendererContract.SCENE_EMPTY) != 0 || (replacement.words().getFirst() & empty) != empty) {
            throw new AssertionError("Negative-coordinate ring slot did not replace the old solid cell: " + replacement);
        }

        moveCamera(world, -512);
        test.waitFor(client -> client.player.getX() < -500
            && client.level.getChunkSource().getChunk(wrapped.getX() >> 4, wrapped.getZ() >> 4, ChunkStatus.FULL, false) == null
            && !IrisOpticalScene.terrainPublished(client.level, wrapped), 600);
        moveCamera(world, 0);
        test.waitFor(client -> client.player.getX() > 0 && IrisOpticalScene.terrainPublished(client.level, changed), 600);
        int epoch = test.computeOnClient(client -> ClientShaderHistory.opticalEpoch());
        var reload = test.computeOnClient(client -> client.reloadResourcePacks());
        test.waitFor(client -> reload.isDone(), 600);
        reload.join();
        test.waitFor(client -> ClientShaderHistory.opticalEpoch() != epoch
            && IrisOpticalScene.terrainPublished(client.level, unchanged, changed), 600);
    }

    private static void moveCamera(TestServerContext world, int offset) {
        world.runOnServer(server -> {
            var viewer = server.getPlayerList().getPlayers().getFirst();
            viewer.teleportTo(viewer.level(), CAMERA.getX() + offset + 0.5, CAMERA.getY() + 0.5,
                CAMERA.getZ() + 0.5, Set.of(), 0, 35, false);
        });
    }

    private static List<Float> receiverStatus(ClientGameTestContext test, TestServerContext world, BlockPos receiver) {
        var angles = world.computeOnServer(server -> {
            var viewer = server.getPlayerList().getPlayers().getFirst();
            double dx = receiver.getX() + 0.5 - viewer.getX(), dz = receiver.getZ() + 0.5 - viewer.getZ();
            double dy = receiver.getY() + 1.0 - viewer.getEyeY();
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            float pitch = (float) Math.toDegrees(Math.atan2(-dy, Math.hypot(dx, dz)));
            viewer.teleportTo(viewer.level(), viewer.getX(), viewer.getY(), viewer.getZ(), Set.of(), yaw, pitch, false);
            return List.of(yaw, pitch);
        });
        test.waitFor(client -> Math.abs(client.player.getYRot() - angles.getFirst()) < 0.1
            && Math.abs(client.player.getXRot() - angles.getLast()) < 0.1, 600);
        ShaderOpticsClientGameTest.awaitRenderedFrames(test, 3);
        test.takeScreenshot("local-shadow-deferred-x" + receiver.getX());
        return ShaderOpticsClientGameTest.readLinearCenter(test);
    }

    private static int blockLight(int word) {
        return (word >>> RendererContract.SCENE_BLOCK_LIGHT_SHIFT) & 15;
    }

    private record Validity(int size, List<Integer> words) {}

    private static Validity validity(ClientGameTestContext test, BlockPos... positions) {
        return test.computeOnClient(client -> {
            var pipeline = Iris.getPipelineManager().getPipelineNullable();
            try {
                var field = IrisRenderingPipeline.class.getDeclaredField("customImages");
                field.setAccessible(true);
                for (Object image : (Set<?>) field.get(pipeline)) {
                    if (!(image instanceof GlImage optical) || !optical.getName().equals("veiledOpticalValidity")) continue;
                    int texture = optical.getId();
                    int size = GL45C.glGetTextureLevelParameteri(texture, 0, GL45C.GL_TEXTURE_WIDTH);
                    return ShaderFixturePixels.readPacked(0, () -> {
                        var values = new ArrayList<Integer>();
                        for (var position : positions) {
                            int[] word = new int[1];
                            GL45C.glGetTextureSubImage(texture, 0, Math.floorMod(position.getX(), size),
                                Math.floorMod(position.getY(), size), Math.floorMod(position.getZ(), size),
                                1, 1, 1, GL45C.GL_RED_INTEGER, GL45C.GL_UNSIGNED_INT, word);
                            values.add(word[0]);
                        }
                        int error = GL45C.glGetError();
                        if (error != GL45C.GL_NO_ERROR) throw new AssertionError("Optical validity readback failed with GL error " + error);
                        return new Validity(size, values);
                    });
                }
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError("Cannot access the Iris validity image", failure);
            }
            throw new AssertionError("Missing optical validity image");
        });
    }

    private static void checkWiderCoverage(ClientGameTestContext test, TestServerContext world, Properties options) {
        world.runOnServer(server -> {
            var viewer = server.getPlayerList().getPlayers().getFirst();
            var level = viewer.level();
            for (BlockPos pos : BlockPos.betweenClosed(DISTANT_RECEIVER.offset(-1, -2, 0), DISTANT_RECEIVER.offset(1, 1, 0))) {
                level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            }
            level.setBlockAndUpdate(DISTANT_LIGHT, Blocks.GLOWSTONE.defaultBlockState());
            viewer.teleportTo(level, CAMERA.getX() + 0.5, CAMERA.getY() + 0.5, CAMERA.getZ() + 0.5, Set.of(), 0, 0, false);
        });
        test.waitFor(client -> client.player.getXRot() == 0.0f
            && client.level.getBlockState(DISTANT_RECEIVER).is(Blocks.STONE)
            && client.level.getBlockState(DISTANT_LIGHT).is(Blocks.GLOWSTONE), 600);
        for (String size : List.of("64", "80")) {
            var checks = new Properties();
            checks.putAll(options);
            checks.setProperty("LPV_SIZE", size);
            configureDebug(test, checks, "26");
            ShaderOpticsClientGameTest.awaitTerrain(test, DISTANT_RECEIVER, DISTANT_LIGHT);
            ShaderOpticsClientGameTest.awaitRenderedFrames(test, SETTLE_FRAMES);
            var status = ShaderOpticsClientGameTest.readLinearCenter(test);
            boolean traced = status.get(0) < 0.2f && status.get(1) > 0.7f && status.get(2) < 0.3f;
            boolean outOfRange = status.get(0) < 0.2f && status.get(2) > 0.9f;
            if (size.equals("80") ? !traced : !outOfRange) {
                throw new AssertionError("Unexpected distant receiver status at LPV size " + size + ": " + status);
            }
            String fixture = "local-shadows-distance-lpv" + size;
            test.takeScreenshot(fixture);
            ShaderFixtureCapture.write(test, fixture, checks, Map.of("centerStatusRgb", status));
        }
    }

    private static void configureDebug(ClientGameTestContext test, Properties options, String debug) {
        options.setProperty("VEILED_RENDER_DEBUG", debug);
        ShaderOpticsClientGameTest.configureShader(test, options);
        ShaderOpticsClientGameTest.requireVeiledShader(test, options);
    }

    // One position in each section of the optical volume around the camera.
    private static BlockPos[] volume(int size) {
        var low = CAMERA.offset(-size / 2, -size / 2, -size / 2);
        var high = CAMERA.offset(size / 2 - 1, size / 2 - 1, size / 2 - 1);
        return BlockPos.betweenClosedStream(low.getX() >> 4, low.getY() >> 4, low.getZ() >> 4,
                high.getX() >> 4, high.getY() >> 4, high.getZ() >> 4)
            .map(section -> new BlockPos(section.getX() * 16 + 8, section.getY() * 16 + 8, section.getZ() * 16 + 8))
            .toArray(BlockPos[]::new);
    }

    private static void makeField(ServerPlayer player) {
        var level = player.level();
        var server = level.getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set midnight");
        for (BlockPos pos : BlockPos.betweenClosed(-10, 99, -10, 22, 108, 22)) {
            boolean ledge = pos.getY() == 101 && pos.getZ() >= 7 && pos.getX() >= 4 && pos.getX() <= 15;
            level.setBlockAndUpdate(pos, (pos.getY() == 99 ? Blocks.STONE : pos.getY() == 100 || ledge ? Blocks.SAND : Blocks.AIR).defaultBlockState());
        }
        for (int i = 0; i < GRASS.size(); i++) {
            level.setBlockAndUpdate(GRASS.get(i), (i % 3 == 1 ? Blocks.DEAD_BUSH : i % 3 == 2 ? Blocks.TALL_DRY_GRASS : Blocks.SHORT_DRY_GRASS).defaultBlockState());
        }
        level.setBlockAndUpdate(GRASS.getLast(), Blocks.SHORT_DRY_GRASS.defaultBlockState());
        player.setGameMode(GameType.SPECTATOR);
        player.teleportTo(level, CAMERA.getX() + 0.5, CAMERA.getY() + 0.5, CAMERA.getZ() + 0.5, Set.of(), 0, 35, false);
    }
}
