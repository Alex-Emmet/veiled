package net.methanium.veiled.mixin.editor;

import net.methanium.veiled.map.runtime.EditorWorldMutationTracker;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.ExecutionCommandSource;
import net.minecraft.commands.execution.ExecutionContext;
import net.minecraft.commands.execution.Frame;
import net.minecraft.commands.execution.tasks.ExecuteCommand;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ExecuteCommand.class)
public abstract class EditorCommandMixin {
    // This runs after /execute has resolved its world and source transformations.
    @Inject(method = "execute(Lnet/minecraft/commands/ExecutionCommandSource;Lnet/minecraft/commands/execution/ExecutionContext;Lnet/minecraft/commands/execution/Frame;)V",
        at = @At("HEAD"), cancellable = true)
    private void veiled$protectEditorCommand(ExecutionCommandSource<?> source, ExecutionContext<?> context, Frame frame, CallbackInfo ci) {
        if (!(source instanceof CommandSourceStack stack)) return;
        if (EditorWorldMutationTracker.protectedForSave(stack.getLevel())) {
            stack.sendFailure(Component.translatable("error.veiled.map.workspace_saving"));
            ci.cancel();
            return;
        }
        EditorWorldMutationTracker.contentChanged(stack.getLevel());
    }
}
