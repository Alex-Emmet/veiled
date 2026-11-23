package net.methanium.veiled.mixin.persistence;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.nio.file.Path;
import java.util.Optional;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.server.connection.CheckedPlayerDataSave;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.Util;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerDataStorage.class)
public abstract class PlayerDataStorageTraceMixin implements CheckedPlayerDataSave {
    @Unique private final ThreadLocal<boolean[]> veiled$checkedSave = new ThreadLocal<>();

    @Override
    public void veiled$saveChecked(Player player) {
        var installed = new boolean[1];
        veiled$checkedSave.set(installed);
        try {
            ((PlayerDataStorage) (Object) this).save(player);
        } finally {
            veiled$checkedSave.remove();
        }
        if (!installed[0]) throw new IllegalStateException("Could not save persistent placement for " + player.getUUID());
    }

    @WrapOperation(method = "save", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/util/Util;safeReplaceFile(Ljava/nio/file/Path;Ljava/nio/file/Path;Ljava/nio/file/Path;)V"))
    private void veiled$recordSave(Path target, Path replacement, Path backup, Operation<Void> original) {
        var installed = veiled$checkedSave.get();
        if (installed == null) original.call(target, replacement, backup);
        else installed[0] = Util.safeReplaceOrMoveFile(target, replacement, backup, false);
    }

    @Inject(method = "load(Lnet/minecraft/server/players/NameAndId;)Ljava/util/Optional;", at = @At("HEAD"))
    private void veiled$beforeLoad(NameAndId identity, CallbackInfoReturnable<Optional<CompoundTag>> cir) {
        Veiled.LOGGER.debug("[LOGIN] PlayerDataStorage.load BEGIN {}", identity);
    }

    @Inject(method = "load(Lnet/minecraft/server/players/NameAndId;)Ljava/util/Optional;", at = @At("RETURN"))
    private void veiled$afterLoad(NameAndId identity, CallbackInfoReturnable<Optional<CompoundTag>> cir) {
        Veiled.LOGGER.debug("[LOGIN] PlayerDataStorage.load END {} present={}", identity,
            cir.getReturnValue().isPresent());
    }
}
