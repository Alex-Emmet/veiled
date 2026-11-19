package net.methanium.veiled.mixin.client.observer;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.session.*;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.Vec3;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.game.session.state.MatchPhase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AvatarRenderer.class)
public abstract class PlayerNameVisibilityMixin {
    @Inject(method = "shouldShowName(Lnet/minecraft/world/entity/Avatar;D)Z", at = @At("RETURN"), cancellable = true)
    private void veiled$hideNamesUnlessLookedAt(Avatar avatar, double distance, CallbackInfoReturnable<Boolean> callback) {
        if (avatar instanceof Player target && net.methanium.veiled.client.session.ClientAudienceState.inObservedMatch()
                && net.methanium.veiled.client.session.ClientAudienceState.isOrdinaryObserver(target.getUUID())) {
            var minecraft = Minecraft.getInstance();
            double range = target.isDiscrete() ? 32 : Entity.DEFAULT_NAME_TAG_DISTANCE;
            callback.setReturnValue(!minecraft.gui.hud.isHidden() && target != minecraft.getCameraEntity()
                && distance < range * range);
            return;
        }
        var view = ClientGameState.view();
        if (!(avatar instanceof Player) || view == null || view.phase() == MatchPhase.GAME_END
                || !callback.getReturnValue()) return;

        var camera = Minecraft.getInstance().getCameraEntity();
        if (camera == null) {
            callback.setReturnValue(false);
            return;
        }

        // Raycast beyond attack reach, stopping at blocks and the nearest player.
        Vec3 start = camera.getEyePosition(1);
        Vec3 direction = camera.getViewVector(1).scale(Entity.DEFAULT_NAME_TAG_DISTANCE);
        Vec3 end = camera.pick(Entity.DEFAULT_NAME_TAG_DISTANCE, 1, false).getLocation();
        var hit = ProjectileUtil.getEntityHitResult(camera, start, end,
            camera.getBoundingBox().expandTowards(direction).inflate(1),
            entity -> entity instanceof Player && !entity.isSpectator(), start.distanceToSqr(end));
        if (hit == null || hit.getEntity() != avatar) callback.setReturnValue(false);
    }
}
