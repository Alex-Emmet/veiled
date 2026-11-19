package net.methanium.veiled.mixin.client.presentation;

import java.io.File;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.minecraft.CrashReport;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Client loop and vanilla crash report entry points for opt-in diagnostics. */
@Mixin(Minecraft.class)
public abstract class ClientDiagnosticsMixin {
    /**
     * Successive entries include the preceding render, presentation, frame limiter and
     * event polling. This measures application frame intervals, not GPU execution time.
     */
    @Inject(method = "runTick(Z)V", at = @At("HEAD"))
    private void veiled$recordFrameBoundary(boolean advanceGameTime, CallbackInfo callback) {
        try {
            ClientDiagnostics.frameBoundary((Minecraft) (Object) this);
        } catch (RuntimeException | LinkageError ignored) {
            // Diagnostic failures must not prevent the game from rendering its next frame.
        }
    }

    /** Report the exception only; the full vanilla report contains world and player data. */
    @Inject(method = "saveReport(Ljava/io/File;Lnet/minecraft/CrashReport;I)I", at = @At("HEAD"))
    private static void veiled$recordCrash(File gameDirectory, CrashReport report, int reportExitCode,
                                           CallbackInfoReturnable<Integer> callback) {
        try {
            ClientDiagnostics.error(DiagnosticFailurePoint.CLIENT_CRASH, report.getException());
        } catch (RuntimeException | LinkageError ignored) {
            // Preserve Minecraft's crash report and shutdown path even if diagnostics fail.
        }
    }
}
