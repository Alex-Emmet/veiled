package net.methanium.veiled.gametest.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestRunner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameTestInfo.class)
abstract class GameTestCompletionMixin {
    @Unique private boolean veiled$ticking;

    @WrapMethod(method = "tick")
    private void veiled$trackTick(GameTestRunner runner, Operation<Void> original) {
        veiled$ticking = true;
        try {
            original.call(runner);
        } finally {
            veiled$ticking = false;
        }
    }

    @Inject(method = "succeed", at = @At("HEAD"), cancellable = true)
    private void veiled$completeOnTestTick(CallbackInfo ci) {
        var test = (GameTestInfo) (Object) this;
        var server = test.getLevel().getServer();
        if (server.isSameThread() && (veiled$ticking || test.isDone())) return;

        // Minecraft notifies batch listeners only for results reached during the test tick.
        ci.cancel();
        server.execute(() -> {
            if (!test.isDone()) test.setRunAtTickTime(test.getTick() + 1L, test::succeed);
        });
    }
}
