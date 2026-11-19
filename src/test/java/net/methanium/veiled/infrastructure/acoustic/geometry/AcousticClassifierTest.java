package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.server.connection.*;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticClassifier;

import static org.junit.jupiter.api.Assertions.*;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.List;
import java.util.LinkedHashSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonParser;
import net.methanium.veiled.block.VeiledBlocks;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;

public class AcousticClassifierTest {
    private static Block unknown;
    @BeforeAll public static void loadActualClassificationTags() {
        if (unknown != null) return;
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var border = VeiledBlocks.ROOM_BORDER;
        var key = net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.BLOCK,
            net.minecraft.resources.Identifier.parse("test:unknown_acoustic_block"));
        unknown = net.minecraft.core.Registry.register(BuiltInRegistries.BLOCK, key,
            new Block(net.minecraft.world.level.block.state.BlockBehaviour.Properties.of().noCollision().setId(key)));
        ((MappedRegistry<Block>) BuiltInRegistries.BLOCK).bindAllTagsToEmpty();
        ((MappedRegistry<net.minecraft.world.level.material.Fluid>) BuiltInRegistries.FLUID).bindAllTagsToEmpty();
        ((MappedRegistry<Block>) BuiltInRegistries.BLOCK).bindTags(Map.of(
            AcousticClassifier.AIR, resolve("veiled:acoustic_air"), AcousticClassifier.SOLID, resolve("veiled:acoustic_solid"),
            AcousticClassifier.WATER, resolve("veiled:acoustic_water"),
            net.minecraft.tags.BlockTags.WOODEN_TRAPDOORS, resolve("minecraft:wooden_trapdoors")));
        ((MappedRegistry<net.minecraft.world.level.material.Fluid>) BuiltInRegistries.FLUID).bindTags(Map.of(
            FluidTags.WATER, List.of(BuiltInRegistries.FLUID.wrapAsHolder(Fluids.WATER), BuiltInRegistries.FLUID.wrapAsHolder(Fluids.FLOWING_WATER))));
        BuiltInRegistries.BLOCK.freeze();
        BuiltInRegistries.FLUID.freeze();
    }

    private static List<Holder<Block>> resolve(String tag) {
        Identifier id = Identifier.parse(tag);
        String path = "/data/" + id.getNamespace() + "/tags/block/" + id.getPath() + ".json";
        var input = AcousticClassifierTest.class.getResourceAsStream(path);
        assertNotNull(input, "Missing tag " + tag);
        var blocks = new LinkedHashSet<Holder<Block>>();
        try (var reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
            for (var value : JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("values")) {
                String entry = value.isJsonPrimitive() ? value.getAsString() : value.getAsJsonObject().get("id").getAsString();
                if (entry.startsWith("#")) blocks.addAll(resolve(entry.substring(1)));
                else {
                    Identifier block = Identifier.parse(entry);
                    assertTrue(BuiltInRegistries.BLOCK.containsKey(block), "Unknown block in tag: " + block);
                    blocks.add(BuiltInRegistries.BLOCK.wrapAsHolder(BuiltInRegistries.BLOCK.getValue(block)));
                }
            }
        } catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
        return List.copyOf(blocks);
    }

    @Test void decorativeBlocksAreAirAndKnownWaterPlantsAreWater() {
        var classifier = new AcousticClassifier();
        for (Block block : new Block[]{Blocks.AIR, Blocks.SHORT_GRASS, Blocks.OAK_SIGN, Blocks.OAK_FENCE, Blocks.IRON_BARS})
            assertEquals(AcousticCellType.AIR, classifier.classify(block.defaultBlockState()), block.toString());
        for (Block block : new Block[]{Blocks.WATER, Blocks.KELP, Blocks.SEAGRASS})
            assertEquals(AcousticCellType.WATER, classifier.classify(block.defaultBlockState()), block.toString());
    }
    @Test void structuralBlocksAndUnknownBlocksAreSolid() {
        var classifier = new AcousticClassifier();
        for (Block block : new Block[]{Blocks.STONE, Blocks.GLASS, Blocks.OAK_SLAB, Blocks.OAK_STAIRS, Blocks.COBBLESTONE_WALL,
                Blocks.GLASS_PANE, Blocks.CHEST})
            assertEquals(AcousticCellType.SOLID, classifier.classify(block.defaultBlockState()), block.toString());
        assertEquals(AcousticCellType.ROOM_BORDER, classifier.classify(VeiledBlocks.ROOM_BORDER.defaultBlockState()));
        assertEquals(AcousticCellType.SOLID, classifier.classify(unknown.defaultBlockState()));
    }
    @Test void everyPortalIsAPortalRegardlessOfState() {
        var classifier = new AcousticClassifier();
        for (Block block : new Block[]{Blocks.OAK_DOOR, Blocks.OAK_TRAPDOOR}) {
            for (boolean open : new boolean[]{false, true}) assertEquals(AcousticCellType.PORTAL,
                classifier.classify(block.defaultBlockState().setValue(BlockStateProperties.OPEN, open)));
        }
    }
    @Test void fenceGatesAreAirRegardlessOfState() {
        var classifier = new AcousticClassifier();
        for (var block : BuiltInRegistries.BLOCK) {
            if (!(block instanceof net.minecraft.world.level.block.FenceGateBlock)) continue;
            for (var state : block.getStateDefinition().getPossibleStates()) {
                assertEquals(AcousticCellType.AIR, classifier.classify(state));
                assertNull(AcousticClassifier.portalKind(state));
                assertTrue(net.methanium.veiled.server.connection.PlayerRestrictionHooks.requiresPortalAuthorization(state));
            }
        }
    }
    @Test void waterloggingHonorsSolidPrecedence() {
        var classifier = new AcousticClassifier();
        for (Block block : new Block[]{Blocks.OAK_FENCE, Blocks.IRON_BARS, Blocks.OAK_SIGN}) assertEquals(AcousticCellType.WATER,
            classifier.classify(block.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true)));
        for (Block block : new Block[]{Blocks.OAK_SLAB, Blocks.OAK_STAIRS, Blocks.COBBLESTONE_WALL, Blocks.GLASS_PANE})
            assertEquals(AcousticCellType.SOLID, classifier.classify(block.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true)));
        assertEquals(AcousticCellType.SOLID, classifier.classify(Blocks.CHEST.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true)));
    }
}
