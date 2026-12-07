package net.methanium.veiled.client.atmosphere;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import com.mojang.logging.LogUtils;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

@SuppressWarnings("UnstableApiUsage")
public final class ShaderLightBenchmarkClientGameTest implements FabricClientGameTest {
    private static final List<BlockPos> LIGHTS = new ArrayList<>();
    private static final int[] COUNTS = {1, 4, 12, 24, 24, 12, 4, 1};
    private static final String SETTINGS = """
        CONTACT_NORMAL_OFFSET_PIXELS=1.0
        FOG_VOLUME_LAYOUT=1
        LPV_SIZE=64
        REFLECTION_DEPTH=4
        REFLECTION_WORK=192
        SHADOW_FILTER_QUALITY=2
        VEILED_ACTOR_AMBIENT_OCCLUSION=true
        VEILED_ACTOR_SHADOWS=true
        VEILED_COLORED_CELESTIAL_SHADOWS=true
        VEILED_CONTACT_SHADOWS=true
        VEILED_DIRECT_BLOCK_LIGHTS=true
        VEILED_DIRECT_MATERIALS=true
        VEILED_FILTERED_BLOOM=true
        VEILED_FOG_SHADOWS=true
        VEILED_FOG_VOLUME=true
        VEILED_LAYERED_ATMOSPHERE=true
        VEILED_LOCAL_FOG=true
        VEILED_LPV=true
        VEILED_REFLECTIONS=true
        VEILED_REFLECTION_DENOISE=true
        VEILED_SECONDARY_LIGHTS=true
        VEILED_TAA=true
        VEILED_VARIABLE_PENUMBRA=true
        VEILED_RENDER_DEBUG=0
        """;

    static {
        for (int z : new int[] {4, 10, 16, 22, 30, 38}) {
            for (int x : new int[] {-4, 4, -12, 12}) LIGHTS.add(new BlockPos(x, 101, z));
        }
    }

    @Override public void runTest(ClientGameTestContext test) {
        var options = new Properties();
        try {
            options.load(new java.io.StringReader(SETTINGS));
        } catch (java.io.IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
        ShaderOpticsClientGameTest.inSingleplayerShaderWorld(test, ShaderLightBenchmarkClientGameTest::makeRoom, world -> {
            test.getInput().resizeWindow(1920, 1080);
            ShaderOpticsClientGameTest.configureShader(test, options);
            ShaderOpticsClientGameTest.requireVeiledShader(test, options);
            var size = test.computeOnClient(client -> client.getWindow().getWidth() + "x" + client.getWindow().getHeight());
            LogUtils.getLogger().info("VEILED-BENCH window {}", size);
            for (int pass = 0; pass < COUNTS.length; pass++) {
                int count = COUNTS[pass];
                setLights(world, count);
                test.waitFor(client -> client.levelRenderer.hasRenderedAllSections(), 600);
                ShaderOpticsClientGameTest.awaitTerrain(test, LIGHTS.getFirst(), LIGHTS.get(15));
                ShaderOpticsClientGameTest.awaitRenderedFrames(test, 90);
                LogUtils.getLogger().info("VEILED-BENCH begin lights={} pass={}", count, pass);
                ShaderOpticsClientGameTest.awaitRenderedFrames(test, 300);
                LogUtils.getLogger().info("VEILED-BENCH end lights={} pass={}", count, pass);
                if (pass < COUNTS.length / 2) test.takeScreenshot("bench-lights-" + count);
            }
            setLights(world, 24);
            for (String debug : new String[] {"7", "26", "10"}) {
                options.setProperty("VEILED_RENDER_DEBUG", debug);
                ShaderOpticsClientGameTest.configureShader(test, options);
                ShaderOpticsClientGameTest.requireVeiledShader(test, options);
                ShaderOpticsClientGameTest.awaitRenderedFrames(test, 90);
                test.takeScreenshot("bench-debug-" + debug);
            }
        });
    }

    private static void setLights(TestServerContext world, int count) {
        world.runOnServer(server -> {
            for (int i = 0; i < LIGHTS.size(); i++) {
                var pos = LIGHTS.get(i);
                String block = i >= count ? "air" : switch (i % 3) {
                    case 0 -> "torch";
                    case 1 -> "lantern";
                    default -> "glowstone";
                };
                run(server, "setblock " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " " + block);
            }
        });
    }

    private static void run(MinecraftServer server, String command) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
    }

    private static void makeRoom(ServerPlayer player) {
        var level = player.level();
        var server = level.getServer();
        run(server, "gamerule doDaylightCycle false");
        run(server, "time set midnight");
        for (BlockPos pos : BlockPos.betweenClosed(-24, 99, -6, 24, 109, 44)) {
            var state = pos.getY() == 99 || pos.getY() == 109 ? Blocks.STONE : pos.getY() == 100 ? Blocks.SAND : Blocks.AIR;
            level.setBlock(pos, state.defaultBlockState(), 2);
        }
        Block[] props = {Blocks.OAK_STAIRS, Blocks.OAK_FENCE, Blocks.STONE_SLAB, Blocks.OAK_LEAVES, Blocks.GLASS_PANE,
            Blocks.COBBLESTONE_WALL, Blocks.SPRUCE_STAIRS, Blocks.SHORT_DRY_GRASS};
        int index = 0;
        for (int z = 2; z <= 42; z += 3) {
            for (int x = -20; x <= 20; x += 3) {
                if (Math.abs(x) <= 1 && z < 8) continue;
                var state = props[index++ % props.length].defaultBlockState();
                if (state.hasProperty(BlockStateProperties.PERSISTENT)) state = state.setValue(BlockStateProperties.PERSISTENT, true);
                level.setBlockAndUpdate(new BlockPos(x, 101, z + 1), state);
            }
        }
        for (int i = 0; i < 8; i++) {
            int x = i % 2 == 0 ? -6 : 6;
            int z = 6 + 4 * (i / 2);
            run(server, "summon " + (i % 3 == 2 ? "armor_stand" : "villager") + " " + x + ".5 101 " + z
                + ".5 {NoAI:1b,Silent:1b,Invulnerable:1b,PersistenceRequired:1b}");
        }
        player.setGameMode(GameType.SPECTATOR);
        player.teleportTo(level, 0.5, 104.5, -3.5, Set.of(), 0, 20, false);
    }
}
