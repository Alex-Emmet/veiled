package net.methanium.veiled.client.atmosphere;

import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.awaitRenderedFrames;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.captureWithDiagnostics;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.configureShader;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.inShaderWorld;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.requireOptions;

import com.mojang.math.Transformation;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import org.joml.Vector3f;

@SuppressWarnings("UnstableApiUsage")
public final class ShaderWaterTextClientGameTest implements FabricClientGameTest {
    private static final int SETTLE_FRAMES = 12;

    @Override public void runTest(ClientGameTestContext test) {
        test.runOnClient(client -> {
            client.options.entityShadows().set(false);
            client.gameRenderer.setRenderBlockOutline(false);
        });
        var options = new Properties();
        for (String option : Set.of("VEILED_LPV", "VEILED_DIRECT_BLOCK_LIGHTS", "VEILED_REFLECTIONS",
                "VEILED_WATER_REFRACTION", "VEILED_LAYERED_ATMOSPHERE")) options.setProperty(option, "true");
        options.setProperty("VEILED_RENDER_DEBUG", "31");
        configureShader(test, options);
        inShaderWorld(test, world -> {
            world.runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                var level = player.level();
                for (BlockPos pos : BlockPos.betweenClosed(0, 100, 0, 14, 109, 12)) {
                    int x = pos.getX(), y = pos.getY(), z = pos.getZ();
                    boolean room = x == 0 || x == 14 || z == 0 || z == 12 || y == 100 || y == 109
                        || x <= 2 && y == 103;
                    boolean pool = x >= 3 && x <= 13 && z >= 1 && z <= 11 && y >= 101 && y <= 102;
                    boolean rim = pool && (x == 3 || x == 13 || z == 1 || z == 11);
                    var block = room || rim ? Blocks.STONE : pool ? Blocks.WATER : Blocks.AIR;
                    level.setBlockAndUpdate(pos, block.defaultBlockState());
                }
                player.setGameMode(GameType.ADVENTURE);
                player.teleportTo(level, 2.5, 104, 6.5, Set.of(), -90, 30, false);
            });
            test.waitFor(client -> client.level.getBlockState(new BlockPos(7, 102, 6)).is(Blocks.WATER)
                && client.levelRenderer.hasRenderedAllSections(), 600);
            requireOptions(test, options);
            awaitRenderedFrames(test, SETTLE_FRAMES);
            var clear = captureWaterPixels(test, "shader-water-clear", options);
            var tagId = world.computeOnServer(server -> {
                var level = server.getPlayerList().getPlayers().getFirst().level();
                var tag = Objects.requireNonNull(EntityTypes.TEXT_DISPLAY.create(level, EntitySpawnReason.COMMAND));
                tag.setText(Component.literal("Water fixture"));
                tag.setFlags(Display.TextDisplay.FLAG_SEE_THROUGH);
                tag.setTextOpacity((byte) 64);
                tag.setBackgroundColor(0);
                tag.setBillboardConstraints(Display.BillboardConstraints.CENTER);
                tag.setTransformation(new Transformation(null, null, new Vector3f(1.5f), null));
                tag.setPos(5.5, 103.4, 9.0);
                level.addFreshEntity(tag);
                return tag.getId();
            });
            test.waitFor(client -> client.level.getEntity(tagId) != null, 200);
            awaitRenderedFrames(test, SETTLE_FRAMES);
            var disjoint = captureWaterPixels(test, "shader-water-text-disjoint", options);
            world.runOnServer(server -> {
                var level = server.getPlayerList().getPlayers().getFirst().level();
                Objects.requireNonNull(level.getEntity(tagId)).setPos(5.5, 103.4, 6.5);
            });
            test.waitFor(client -> Math.abs(Objects.requireNonNull(client.level.getEntity(tagId)).getZ() - 6.5) < 0.1, 200);
            awaitRenderedFrames(test, SETTLE_FRAMES);
            var overlap = captureWaterPixels(test, "shader-water-text-overlap", options);

            if (clear.hit() < 400 || disjoint.hit() < clear.hit() * 0.8 || overlap.hit() < 400
                    || overlap.hit() >= disjoint.hit() || overlap.unknown() <= disjoint.unknown()) {
                throw new AssertionError("Unexpected water coverage samples: clear=" + clear + ", disjoint=" + disjoint
                    + ", overlap=" + overlap);
            }
        });
    }

    private record WaterPixels(int hit, int unknown) {}

    private static WaterPixels captureWaterPixels(ClientGameTestContext test, String name, Properties options) {
        test.runOnClient(client -> client.particleEngine.clearParticles());
        awaitRenderedFrames(test, 1);
        return waterPixels(captureWithDiagnostics(test, name, options));
    }

    private static WaterPixels waterPixels(Path screenshot) {
        try {
            var image = ImageIO.read(screenshot.toFile());
            int hit = 0, unknown = 0;
            for (int y = image.getHeight() / 4; y < 3 * image.getHeight() / 4; y++) {
                for (int x = image.getWidth() / 4; x < 3 * image.getWidth() / 4; x++) {
                    int rgb = image.getRGB(x, y);
                    int red = (rgb >>> 16) & 255, green = (rgb >>> 8) & 255, blue = rgb & 255;
                    if (green > red + 25 && green > blue + 25) hit++;
                    if (red > green + 25 && blue > green + 25) unknown++;
                }
            }
            return new WaterPixels(hit, unknown);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
