package net.methanium.veiled.client.atmosphere;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.methanium.veiled.client.atmosphere.scene.IrisOpticalScene;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;

@SuppressWarnings("UnstableApiUsage")
public final class ShaderLocalShadowClientGameTest implements FabricClientGameTest {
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
                        checks.setProperty("VEILED_RENDER_DEBUG", debug);
                        ShaderOpticsClientGameTest.configureShader(test, checks);
                        ShaderOpticsClientGameTest.requireVeiledShader(test, checks);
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
            checks.setProperty("VEILED_RENDER_DEBUG", "26");
            ShaderOpticsClientGameTest.configureShader(test, checks);
            ShaderOpticsClientGameTest.requireVeiledShader(test, checks);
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
