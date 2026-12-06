package net.methanium.veiled.client.atmosphere;

import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.map.model.geometry.RectangleArea;
import net.methanium.veiled.map.validation.MapOpticalPaletteValidator;
import net.methanium.veiled.network.atmosphere.OpticalCaptureHintsPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;

// Debug 25 colours a reflection's trace outcome: blue is certified sky, magenta is unknown, grey is a resolved hit.
@SuppressWarnings("UnstableApiUsage")
public final class ShaderExteriorClientGameTest implements FabricClientGameTest {
    private static final int AIR_SECTION = 7;
    private static final BlockPos FLOOR = new BlockPos(8, 100, 8);
    private static final BlockPos CEILING = new BlockPos(8, 106, 8);

    @Override public void runTest(ClientGameTestContext test) {
        var options = ShaderOpticsClientGameTest.configureShader(test, "exterior-continuation");
        // An integrated server tolerates the long first compile of this reflection variant.
        try (var singleplayer = test.worldBuilder().create()) {
            var world = singleplayer.getServer();
            world.runOnServer(server -> makeColumn(server.getPlayerList().getPlayers().getFirst()));
            test.waitFor(client -> client.level != null && client.level.getBlockState(FLOOR).is(Blocks.GOLD_BLOCK), 600);
            var foreign = test.computeOnClient(client -> foreignContent(client));
            if (!foreign.isEmpty()) throw new AssertionError("The fixture must run with supported geometry sources only: " + foreign);
            var missing = settle(test, "missing-hint");
            sendHint(world);
            var sky = settle(test, "open-sky");
            world.runOnServer(server -> fillCeiling(server.getPlayerList().getPlayers().getFirst(), Blocks.STONE));
            test.waitFor(client -> client.level.getBlockState(CEILING).is(Blocks.STONE), 600);
            var enclosed = settle(test, "enclosed");
            world.runOnServer(server -> fillCeiling(server.getPlayerList().getPlayers().getFirst(), Blocks.GLASS));
            test.waitFor(client -> client.level.getBlockState(CEILING).is(Blocks.GLASS), 600);
            var window = settle(test, "window");
            var stainedGlass = Blocks.STAINED_GLASS.pick(DyeColor.BLUE);
            world.runOnServer(server -> fillCeiling(server.getPlayerList().getPlayers().getFirst(), stainedGlass));
            test.waitFor(client -> client.level.getBlockState(CEILING).is(stainedGlass), 600);
            var stainedWindow = settle(test, "stained-window");
            world.runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                fillCeiling(player, Blocks.STONE);
                for (BlockPos pos : BlockPos.betweenClosed(6, CEILING.getY(), 6, 10, CEILING.getY(), 10)) {
                    player.level().setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                }
            });
            test.waitFor(client -> client.level.getBlockState(CEILING).isAir()
                && client.level.getBlockState(CEILING.offset(3, 0, 0)).is(Blocks.STONE), 600);
            var opening = settle(test, "opening");
            ShaderFixtureCapture.write(test, "exterior-continuation", options, Map.of("missingHint", missing, "openSky", sky,
                "enclosedMirror", enclosed, "glassWindow", window, "stainedWindow", stainedWindow, "ceilingOpening", opening));

            // The same patch must be unknown without a proof, certified with one, and resolved under the ceiling.
            for (int i = 0; i < sky.size(); i++) {
                if (!isEscape(sky.get(i))) continue;
                if (!isUnknown(missing.get(i))) throw new AssertionError("Pixel " + i + " was not unknown without a proof: " + missing.get(i));
                if (!isHit(enclosed.get(i))) throw new AssertionError("Pixel " + i + " did not resolve the ceiling hit: " + enclosed.get(i));
                if (!isUnknown(window.get(i))) throw new AssertionError("Pixel " + i + " was not unknown through glass: " + window.get(i));
                if (!isEscape(stainedWindow.get(i))) throw new AssertionError("Pixel " + i + " did not certify sky through stained glass: " + stainedWindow.get(i));
                if (!isEscape(opening.get(i))) throw new AssertionError("Pixel " + i + " did not certify sky through the opening: " + opening.get(i));
            }
            // The clear glass sprite has opaque texels and cannot use the volume approximation.
            if (window.stream().anyMatch(ShaderExteriorClientGameTest::isEscape)) {
                throw new AssertionError("Clear glass with opaque texels certified sky: " + window);
            }
            // Off-centre pixels tilt their rays out of the column before the build limit, so only part of the patch qualifies.
            if (sky.stream().filter(ShaderExteriorClientGameTest::isEscape).count() * 4 < sky.size()) {
                throw new AssertionError("The published open air column certified too few pixels: " + sky);
            }
        }
    }

    private static List<String> foreignContent(net.minecraft.client.Minecraft client) {
        var blocks = BuiltInRegistries.BLOCK.keySet().stream()
            .filter(id -> !id.getNamespace().equals("minecraft") && !id.getNamespace().equals("veiled"))
            .map(Object::toString).limit(8);
        var resources = client.getResourceManager().listResources("blockstates", id -> true).entrySet().stream()
            .filter(entry -> !trusted(entry.getKey().getNamespace(), entry.getValue().sourcePackId(), false))
            .map(entry -> entry.getKey() + " from " + entry.getValue().sourcePackId()).limit(8);
        var models = client.getResourceManager().listResources("models", id -> id.getNamespace().equals("minecraft")
                || id.getNamespace().equals("veiled")).entrySet().stream()
            .filter(entry -> !trusted(entry.getKey().getNamespace(), entry.getValue().sourcePackId(), true))
            .map(entry -> entry.getKey() + " from " + entry.getValue().sourcePackId()).limit(8);
        return java.util.stream.Stream.of(blocks, resources, models).flatMap(stream -> stream).toList();
    }

    // Mirrors IrisOpticalScene's pack rule; Sodium models are additionally bounds-checked in the client.
    private static boolean trusted(String namespace, String pack, boolean model) {
        return namespace.equals("minecraft") ? pack.equals("vanilla") || model && pack.equals("sodium") : pack.equals("veiled");
    }

    private static List<List<Float>> settle(ClientGameTestContext test, String state) {
        // Section 7 holds the start of the proven air column that the open-sky trace enters.
        ShaderOpticsClientGameTest.awaitTerrain(test, FLOOR, CEILING, new BlockPos(8, AIR_SECTION * 16 + 4, 8));
        test.waitFor(client -> client.levelRenderer.hasRenderedAllSections(), 600);
        ShaderOpticsClientGameTest.awaitRenderedFrames(test, 24);
        test.takeScreenshot("exterior-continuation-" + state);
        // A pixel with any non-finite channel is invalid as a whole; the JSON evidence also cannot store NaN.
        return ShaderOpticsClientGameTest.readLinearPatch(test, 2).stream()
            .map(pixel -> pixel.stream().allMatch(Float::isFinite) ? pixel : List.of(-1.0f, -1.0f, -1.0f)).toList();
    }

    private static boolean isEscape(List<Float> status) {
        return status.get(0) < 0.2f && status.get(1) > 0.4f && status.get(2) > 0.8f;
    }

    private static boolean isUnknown(List<Float> status) {
        return status.get(0) > 0.8f && status.get(1) < 0.2f && status.get(2) > 0.4f;
    }

    // Debug 25 marks a resolved, non-terminal hit in grey.
    private static boolean isHit(List<Float> status) {
        return status.stream().allMatch(value -> Math.abs(value - 0.6f) < 0.05f);
    }

    private static void sendHint(TestServerContext world) {
        world.runOnServer(server -> {
            var player = server.getPlayerList().getPlayers().getFirst();
            var palette = new MapOpticalPaletteValidator(new RectangleArea(0, 0, 15, 15), 0, 15);
            var identity = new OpticalCaptureHintsPayload.Identity(UUID.randomUUID(),
                HexFormat.of().formatHex(new byte[32]), palette.report().fingerprint());
            ServerPlayNetworking.send(player, new OpticalCaptureHintsPayload(player.level().dimension().identifier(),
                identity, new ChunkPos(0, 0), AIR_SECTION, List.of()));
        });
    }

    private static void makeColumn(ServerPlayer player) {
        var level = player.level();
        for (BlockPos pos : BlockPos.betweenClosed(0, 99, 0, 15, AIR_SECTION * 16 + 15, 15)) {
            var block = pos.getY() == 99 ? Blocks.STONE : pos.getY() == 100 ? Blocks.GOLD_BLOCK : Blocks.AIR;
            level.setBlockAndUpdate(pos, block.defaultBlockState());
        }
        player.setGameMode(GameType.SPECTATOR);
        // Looking straight down keeps the reflected ray inside the chunk's air column up to the build limit.
        player.teleportTo(level, 8.5, 102.0, 8.5, Set.of(), 0, 90, false);
    }

    private static void fillCeiling(ServerPlayer player, net.minecraft.world.level.block.Block block) {
        for (BlockPos pos : BlockPos.betweenClosed(0, CEILING.getY(), 0, 15, CEILING.getY(), 15)) {
            player.level().setBlockAndUpdate(pos, block.defaultBlockState());
        }
    }
}
