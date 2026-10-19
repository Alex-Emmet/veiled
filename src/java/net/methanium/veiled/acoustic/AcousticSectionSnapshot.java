package net.methanium.veiled.acoustic;

import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.block.state.BlockState;

/** Owns a detached section palette. No mutable palette reference escapes this object. */
public final class AcousticSectionSnapshot {
    private final PalettedContainer<BlockState> states;

    public AcousticSectionSnapshot(PalettedContainer<BlockState> source) {
        states = source.copy();
    }

    public BlockState stateAt(int x, int y, int z) { return states.get(x & 15, y & 15, z & 15); }
}
