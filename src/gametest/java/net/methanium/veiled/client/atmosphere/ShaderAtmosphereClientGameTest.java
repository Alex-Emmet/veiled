package net.methanium.veiled.client.atmosphere;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;

@SuppressWarnings("UnstableApiUsage")
public final class ShaderAtmosphereClientGameTest implements FabricClientGameTest {
    private static final BlockPos GLASS = new BlockPos(-1, 142, 6);

    @Override public void runTest(ClientGameTestContext test) {
        for (String fixture : List.of("atmosphere-endpoint", "atmosphere-prefix")) {
            var options = ShaderOpticsClientGameTest.configureShader(test, fixture);
            ShaderOpticsClientGameTest.inShaderWorld(test, ShaderAtmosphereClientGameTest::prepare, world -> {
                test.waitFor(client -> client.player.getY() == 141 && client.level.getBlockState(GLASS).is(Blocks.GLASS)
                    && client.levelRenderer.hasRenderedAllSections(), 600);
                ShaderOpticsClientGameTest.requireVeiledShader(test, options);
                ShaderOpticsClientGameTest.awaitRenderedFrames(test, 12);

                var coverage = decode(test.takeScreenshot(fixture + "-coverage"));
                if (coverage.diagnosticPixels() < coverage.sampledPixels() / 4) {
                    throw new AssertionError(fixture + " output did not contain the atmosphere diagnostic encoding: " + coverage);
                }
                ShaderFixtureCapture.write(test, fixture, options, Map.of("opaqueDiagnosticCoverage", coverage));
                if (Boolean.getBoolean("veiled.shader.timings")) ShaderOpticsClientGameTest.awaitRenderedFrames(test, 120);
            });
        }
    }

    private static void prepare(ServerPlayer player) {
        var level = player.level();
        var clock = level.dimensionType().defaultClock().orElseThrow();
        level.clockManager().setTotalTicks(clock, 6_000);
        level.clockManager().setPaused(clock, true);
        level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, level.getServer());

        for (BlockPos pos : BlockPos.betweenClosed(-8, 140, -3, 8, 140, 30)) {
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        }
        for (BlockPos pos : BlockPos.betweenClosed(-4, 141, 13, 4, 144, 13)) {
            if (Math.abs(pos.getX()) > 1 || pos.getY() == 144) {
                level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            }
        }
        for (BlockPos pos : BlockPos.betweenClosed(-4, 141, 9, -3, 144, 9)) {
            level.setBlockAndUpdate(pos, Blocks.OAK_LEAVES.defaultBlockState());
        }
        level.setBlockAndUpdate(GLASS, Blocks.GLASS.defaultBlockState());
        player.setGameMode(GameType.ADVENTURE);
        player.teleportTo(level, 0.5, 141, 0.5, Set.of(), 0, 0, false);
    }

    private static Coverage decode(Path screenshot) {
        try {
            var image = ImageIO.read(screenshot.toFile());
            int sampled = 0, diagnostic = 0, fogCached = 0, fogFallback = 0, ambientKnown = 0, cloudCached = 0, cloudFallback = 0;
            int[] fogReasons = new int[6], cloudReasons = new int[6];

            for (int y = image.getHeight() / 5; y < image.getHeight() * 3 / 4; y++) {
                for (int x = image.getWidth() / 8; x < image.getWidth() * 7 / 8; x++) {
                    sampled++;
                    int rgb = image.getRGB(x, y);
                    int red = (rgb >>> 16) & 255, green = (rgb >>> 8) & 255, blue = rgb & 255;
                    int flags = (red + 4) / 8;
                    int fog = (green + 25) / 51, cloud = (blue + 25) / 51;
                    if (flags > 31 || Math.abs(red - 8 * flags) > 1
                            || Math.abs(green - 51 * fog) > 1 || Math.abs(blue - 51 * cloud) > 1
                            || Integer.bitCount(flags & 3) != 1 || Integer.bitCount(flags & 24) != 1) continue;

                    diagnostic++;
                    fogReasons[fog]++;
                    cloudReasons[cloud]++;
                    fogCached += flags & 1;
                    fogFallback += (flags >>> 1) & 1;
                    ambientKnown += (flags >>> 2) & 1;
                    cloudCached += (flags >>> 3) & 1;
                    cloudFallback += (flags >>> 4) & 1;
                }
            }
            return new Coverage(sampled, diagnostic, fogCached, fogFallback, ambientKnown, cloudCached, cloudFallback, fogReasons, cloudReasons);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private record Coverage(int sampledPixels, int diagnosticPixels, int fogCached, int fogFallback, int ambientKnown,
            int cloudCached, int cloudFallback, int[] fogReasons, int[] cloudReasons) {}
}
