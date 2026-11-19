package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.block.state.BlockState;

/** Owns a detached section palette. No mutable palette reference escapes this object. */
public final class AcousticSectionSnapshot {
    private final PalettedContainer<BlockState> states;

    public AcousticSectionSnapshot(PalettedContainer<BlockState> source) {
        states = source.copy();
    }

    public BlockState stateAt(int x, int y, int z) { return states.get(x & 15, y & 15, z & 15); }

    @FunctionalInterface
    public interface SectionStateConsumer {
        void accept(int x, int y, int z, BlockState state);
    }

    public void forEachState(SectionStateConsumer consumer) {
        for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
            consumer.accept(x, y, z, states.get(x, y, z));
    }
}
