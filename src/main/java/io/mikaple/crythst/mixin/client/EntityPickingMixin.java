package io.mikaple.crythst.mixin.client;

import io.mikaple.crythst.integration.minecraft.PlayerGravity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Applies the gravity frame to the eye/view vectors used by
 * {@link Entity#pick(double, float, boolean)}.
 *
 * <p>{@code LocalPlayer.pick} reaches the block ray through this method, so
 * redirecting here is required even when the caller already uses a gravity-frame
 * origin. The redirect only changes the two picking samples; all other entity
 * code keeps vanilla world-up vectors and the camera rotation is not applied a
 * second time.</p>
 */
@Mixin(Entity.class)
public abstract class EntityPickingMixin {
    @Redirect(
            method = "pick",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;getEyePosition(F)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 crythst$pickEyePosition(Entity entity, float partialTicks) {
        return PlayerGravity.eyePosition(entity, partialTicks);
    }

    @Redirect(
            method = "pick",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;getViewVector(F)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 crythst$pickViewVector(Entity entity, float partialTicks) {
        return PlayerGravity.viewVector(entity, partialTicks);
    }
}
