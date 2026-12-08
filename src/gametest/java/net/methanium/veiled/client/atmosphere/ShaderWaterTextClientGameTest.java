package net.methanium.veiled.client.atmosphere;

import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.awaitRenderedFrames;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.awaitTerrain;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.configureShader;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.readLinearCenter;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.requireVeiledShader;

import com.mojang.math.Transformation;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import org.joml.Vector3f;

@SuppressWarnings("UnstableApiUsage")
public final class ShaderWaterTextClientGameTest implements FabricClientGameTest {
    private static final int SETTLE_FRAMES = 12;
    private static final BlockPos SIDE_WATER = new BlockPos(6, 102, 6);
    private static final BlockPos SIDE_BACKGROUND = new BlockPos(9, 102, 6);

    @Override public void runTest(ClientGameTestContext test) {
        test.runOnClient(client -> {
            client.options.improvedTransparency().set(false);
            client.options.entityShadows().set(false);
            client.gameRenderer.setRenderBlockOutline(false);
        });
        var options = configureShader(test, "water");
        ShaderOpticsClientGameTest.inSingleplayerShaderWorld(test, ShaderWaterTextClientGameTest::buildPool, world -> {
            test.waitFor(client -> client.level.getBlockState(new BlockPos(7, 102, 6)).is(Blocks.WATER)
                && client.levelRenderer.hasRenderedAllSections(), 600);
            requireVeiledShader(test, options);
            awaitTerrain(test, new BlockPos(7, 102, 6), new BlockPos(2, 104, 6));
            awaitRenderedFrames(test, SETTLE_FRAMES);
            var clear = captureWaterPixels(test, "shader-water-clear");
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
            var disjoint = captureWaterPixels(test, "shader-water-text-disjoint");
            world.runOnServer(server -> {
                var level = server.getPlayerList().getPlayers().getFirst().level();
                Objects.requireNonNull(level.getEntity(tagId)).setPos(5.5, 103.4, 6.5);
            });
            test.waitFor(client -> Math.abs(Objects.requireNonNull(client.level.getEntity(tagId)).getZ() - 6.5) < 0.1, 200);
            awaitRenderedFrames(test, SETTLE_FRAMES);
            var overlap = captureWaterPixels(test, "shader-water-text-overlap");

            if (clear.hit() < 400 || disjoint.hit() < clear.hit() * 0.8 || overlap.hit() < 400
                    || overlap.hit() >= disjoint.hit() || overlap.unknown() <= disjoint.unknown()) {
                throw new AssertionError("Unexpected water coverage samples: clear=" + clear + ", disjoint=" + disjoint
                    + ", overlap=" + overlap);
            }
            ShaderFixtureCapture.write(test, "water", options, Map.of(
                "clearHit", clear.hit(), "clearUnknown", clear.unknown(),
                "disjointHit", disjoint.hit(), "disjointUnknown", disjoint.unknown(),
                "overlapHit", overlap.hit(), "overlapUnknown", overlap.unknown()));
            if (Boolean.getBoolean("veiled.shader.timings")) awaitRenderedFrames(test, 630);

            world.runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                var level = player.level();
                server.tickRateManager().setFrozen(true);
                Objects.requireNonNull(level.getEntity(tagId)).discard();
                for (BlockPos pos : BlockPos.betweenClosed(1, 101, 1, 13, 108, 11)) {
                    int x = pos.getX(), y = pos.getY(), z = pos.getZ();
                    boolean column = x >= 6 && x <= 8 && z >= 4 && z <= 8;
                    boolean backing = x == 9 && z >= 3 && z <= 9 && y <= 105;
                    var block = backing || column && y == 101 ? Blocks.STONE
                        : column && (y == 102 || y == 103) ? Blocks.WATER : Blocks.AIR;
                    level.setBlockAndUpdate(pos, block.defaultBlockState());
                }
                player.teleportTo(level, 2.5, 101, 6.5, Set.of(), -90, 0, false);
            });
            test.waitFor(client -> client.player.getY() == 101 && client.level.getBlockState(SIDE_WATER).is(Blocks.WATER)
                && client.level.getBlockState(SIDE_BACKGROUND).is(Blocks.STONE), 600);
            awaitTerrain(test, SIDE_WATER, SIDE_BACKGROUND);
            awaitRenderedFrames(test, SETTLE_FRAMES);
            var side = captureWaterPixels(test, "shader-water-side");
            var sideLinear = readLinearCenter(test);

            world.runOnServer(server -> server.getPlayerList().getPlayers().getFirst().level()
                .setBlockAndUpdate(SIDE_WATER.above(), Blocks.GLASS.defaultBlockState()));
            test.waitFor(client -> client.level.getBlockState(SIDE_WATER.above()).is(Blocks.GLASS), 600);
            awaitTerrain(test, SIDE_WATER, SIDE_BACKGROUND);
            awaitRenderedFrames(test, SETTLE_FRAMES);
            var rejectedSide = captureWaterPixels(test, "shader-water-side-unsupported");
            var rejectedLinear = readLinearCenter(test);
            if (side.hit() <= rejectedSide.hit() || sideLinear.get(1) <= sideLinear.get(0)
                    || sideLinear.get(1) <= sideLinear.get(2) || rejectedLinear.get(0) <= rejectedLinear.get(1)
                    || rejectedLinear.get(2) <= rejectedLinear.get(1)) {
                throw new AssertionError("Unexpected side water transmission: supported=" + side + " " + sideLinear
                    + ", unsupported=" + rejectedSide + " " + rejectedLinear);
            }
            ShaderFixtureCapture.write(test, "water-side", options, Map.of(
                "sideTransmissionDiagnosticRgb", sideLinear, "unsupportedSideTransmissionDiagnosticRgb", rejectedLinear,
                "sideHit", side.hit(), "unsupportedSideHit", rejectedSide.hit()));
        });
    }

    private static void buildPool(ServerPlayer player) {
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
    }

    private record WaterPixels(int hit, int unknown) {}

    private static WaterPixels captureWaterPixels(ClientGameTestContext test, String name) {
        test.runOnClient(client -> client.particleEngine.clearParticles());
        awaitRenderedFrames(test, 1);
        return waterPixels(test.takeScreenshot(name));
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
