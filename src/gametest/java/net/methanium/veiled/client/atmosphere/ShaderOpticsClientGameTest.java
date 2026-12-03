package net.methanium.veiled.client.atmosphere;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Set;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import net.methanium.veiled.TestServerProperties;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;

@SuppressWarnings("UnstableApiUsage")
public final class ShaderOpticsClientGameTest implements FabricClientGameTest {
    private static final BlockPos LIGHT = new BlockPos(2, 104, 4);
    private static final BlockPos RECEIVER = new BlockPos(7, 103, 4);
    private static final int LIGHT_SETTLE_FRAMES = 12;
    private static final Set<String> PRESENTATION_OPTIONS = Set.of("DARK_ADAPTATION", "VISUAL_PERSISTENCE", "FILM_GRAIN");

    @Override public void runTest(ClientGameTestContext test) {
        configureShader(test, new Properties());
        inShaderWorld(test, player -> {
            var level = player.level();
            for (BlockPos pos : BlockPos.betweenClosed(0, 100, 0, 8, 105, 8)) {
                boolean wall = pos.getX() == 0 || pos.getX() == 8 || pos.getZ() == 0 || pos.getZ() == 8;
                boolean floorOrCeiling = pos.getY() == 100 || pos.getY() == 105;
                level.setBlockAndUpdate(pos, (wall || floorOrCeiling ? Blocks.STONE : Blocks.AIR).defaultBlockState());
            }
            player.setGameMode(GameType.ADVENTURE);
            player.teleportTo(level, 4.5, 101, 4.5, Set.of(), -90, 0, false);
        }, world -> {
            test.waitFor(client -> Math.abs(client.player.getX() - 4.5) < 0.01 && client.player.getY() == 101
                && client.level.getBlockState(RECEIVER.east()).is(Blocks.STONE), 600);
            requireVeiledShader(test);

            awaitLight(test, false);
            awaitRenderedFrames(test, LIGHT_SETTLE_FRAMES);
            double dark = luminance(test.takeScreenshot("shader-enclosure-dark"));
            double darkRepeat = luminance(test.takeScreenshot("shader-enclosure-dark-repeat"));

            world.runOnServer(server -> server.getPlayerList().getPlayers().getFirst().level()
                .setBlockAndUpdate(LIGHT, Blocks.GLOWSTONE.defaultBlockState()));
            awaitLight(test, true);
            requireVeiledShader(test);
            awaitRenderedFrames(test, LIGHT_SETTLE_FRAMES);
            double bright = luminance(test.takeScreenshot("shader-enclosure-lit"));
            double brightRepeat = luminance(test.takeScreenshot("shader-enclosure-lit-repeat"));

            double repeatVariation = Math.max(Math.abs(dark - darkRepeat), Math.abs(bright - brightRepeat));
            if (Math.min(bright, brightRepeat) <= Math.max(dark, darkRepeat) + repeatVariation) {
                throw new AssertionError("Enclosure receiver did not brighten above repeat variation: dark=" + dark
                    + "/" + darkRepeat + ", lit=" + bright + "/" + brightRepeat);
            }
            if (Boolean.getBoolean("veiled.shader.timings")) awaitRenderedFrames(test, 120);
        });
    }

    static void inShaderWorld(ClientGameTestContext test, Consumer<ServerPlayer> setup,
            Consumer<TestDedicatedServerContext> fixture) {
        var properties = TestServerProperties.ephemeralPort();
        properties.setProperty("max-tick-time", "-1");
        try (var world = test.worldBuilder().createServer(properties); var connection = world.connect()) {
            test.waitFor(client -> client.player != null && client.gui.screen() == null, 600);
            world.runOnServer(server -> setup.accept(server.getPlayerList().getPlayers().getFirst()));
            fixture.accept(world);
        }
    }

    static void configureShader(ClientGameTestContext test, Properties options) {
        test.runOnClient(client -> {
            PRESENTATION_OPTIONS.forEach(option -> options.setProperty(option, "false"));
            Iris.queueShaderPackOptionsFromProperties(options);
            try {
                Iris.reload();
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        });
    }

    static void requireVeiledShader(ClientGameTestContext test) {
        test.runOnClient(client -> {
            var pack = Iris.getCurrentPack().orElseThrow(() -> new AssertionError("Iris did not load a shaderpack"));
            if (!IrisApi.getInstance().isShaderPackInUse()
                    || VeiledPackIdentity.inspect(pack.getShaderPackOptions().getIncludes()) != VeiledPackIdentity.HOST) {
                throw new AssertionError("The Veiled host shaderpack is not active");
            }
            var effective = pack.getShaderPackOptions().getOptionValues();
            for (String option : PRESENTATION_OPTIONS) {
                if (effective.getBooleanValueOrDefault(option)) throw new AssertionError("Unexpected active shader option " + option);
            }
        });
    }

    private static void awaitLight(ClientGameTestContext test, boolean lit) {
        test.waitFor(client -> client.level.getBrightness(LightLayer.SKY, RECEIVER) == 0
            && (client.level.getBrightness(LightLayer.BLOCK, RECEIVER) > 0) == lit
            && client.levelRenderer.hasRenderedAllSections(), 600);
    }

    static void awaitRenderedFrames(ClientGameTestContext test, int frames) {
        int first = test.computeOnClient(client -> SystemTimeUniforms.COUNTER.getAsInt());
        test.waitFor(client -> SystemTimeUniforms.COUNTER.getAsInt() - first >= frames, 1200);
    }

    private static double luminance(Path screenshot) {
        try {
            var image = ImageIO.read(screenshot.toFile());
            int width = image.getWidth();
            int height = image.getHeight();
            double sum = 0;
            int count = 0;
            for (int y = height / 3; y < 2 * height / 3; y++) {
                for (int x = width / 3; x < 2 * width / 3; x++) {
                    int rgb = image.getRGB(x, y);
                    sum += 0.2126 * ((rgb >>> 16) & 255) + 0.7152 * ((rgb >>> 8) & 255) + 0.0722 * (rgb & 255);
                    count++;
                }
            }
            return sum / count;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
