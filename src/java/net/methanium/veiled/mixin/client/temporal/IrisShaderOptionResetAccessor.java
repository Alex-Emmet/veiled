package net.methanium.veiled.mixin.client.temporal;

import net.irisshaders.iris.Iris;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = Iris.class, remap = false)
public interface IrisShaderOptionResetAccessor {
    @Accessor("resetShaderPackOptions")
    static void veiled$setReset(boolean reset) {
        throw new AssertionError();
    }
}
