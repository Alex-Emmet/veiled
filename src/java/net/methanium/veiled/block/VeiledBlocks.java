package net.methanium.veiled.block;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.methanium.veiled.Veiled;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.references.BlockItemId;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;

public final class VeiledBlocks {
    private VeiledBlocks() {}
    public static final BlockItemId ROOM_BORDER_ID = BlockItemId.create(Veiled.id("room_border"), Veiled.id("room_border"));
    public static final Block ROOM_BORDER = Registry.register(BuiltInRegistries.BLOCK, ROOM_BORDER_ID.block(),
        new RoomBorderBlock(BlockBehaviour.Properties.of().noCollision().noOcclusion().instabreak()
            .setId(ROOM_BORDER_ID.block())));
    public static final BlockItemId LANTERN_ID = BlockItemId.create(Veiled.id("lantern"), Veiled.id("lantern"));
    public static final Block LANTERN = Registry.register(BuiltInRegistries.BLOCK, LANTERN_ID.block(),
        new Block(BlockBehaviour.Properties.of().noCollision().noOcclusion().instabreak().lightLevel(state -> 15)
            .setId(LANTERN_ID.block())));

    public static final BlockItemId BUG_ID = BlockItemId.create(Veiled.id("bug"), Veiled.id("bug"));
    public static final Block BUG = Registry.register(BuiltInRegistries.BLOCK, BUG_ID.block(),
        new BugBlock(BlockBehaviour.Properties.of().noCollision().noOcclusion().setId(BUG_ID.block())));

    private static final ResourceKey<Block> DOOR_WEDGE_ID = ResourceKey.create(Registries.BLOCK, Veiled.id("door_wedge"));
    public static final Block DOOR_WEDGE = Registry.register(BuiltInRegistries.BLOCK, DOOR_WEDGE_ID,
        new Block(BlockBehaviour.Properties.of().noCollision().noOcclusion().setId(DOOR_WEDGE_ID)));

    private static final ResourceKey<EntityType<?>> MOUNTED_DEVICE_ID = ResourceKey.create(
        Registries.ENTITY_TYPE, Veiled.id("mounted_device"));
    public static final EntityType<MountedDeviceEntity> MOUNTED_DEVICE = Registry.register(
        BuiltInRegistries.ENTITY_TYPE, MOUNTED_DEVICE_ID,
        EntityType.Builder.<MountedDeviceEntity>of(MountedDeviceEntity::new, MobCategory.MISC).sized(0, 0)
            .clientTrackingRange(5).noUpdateInterval().dontTrackDeltas().noSummon().noSave().build(MOUNTED_DEVICE_ID));

    public static void initialize() {
        Registry.register(BuiltInRegistries.ITEM, ROOM_BORDER_ID.item(), new EditorOnlyBlockItem(ROOM_BORDER,
            new Item.Properties().useBlockDescriptionPrefix().setId(ROOM_BORDER_ID.item())));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.OP_BLOCKS)
            .register(entries -> entries.accept(ROOM_BORDER.asItem()));
    }
}
