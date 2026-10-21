package net.methanium.veiled;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.sounds.SoundEvent;

public final class VeiledSounds {
    public static final Holder.Reference<SoundEvent> DOOR_KNOCK = Registry.registerForHolder(
        BuiltInRegistries.SOUND_EVENT, Veiled.id("door_knock"), SoundEvent.createVariableRangeEvent(Veiled.id("door_knock")));

    private VeiledSounds() {}
    public static void initialize() {}
}
