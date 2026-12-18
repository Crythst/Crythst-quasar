package io.mikaple.crythst.mixin.client;

import io.mikaple.crythst.integration.minecraft.PlayerGravity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Gravity-frame rays for vanilla helpers that sample an entity's eye/look
 * directly instead of going through {@link Entity#pick}.
 *
 * <p>26.4.1's attack-range component builds its melee ray in
 * {@link ProjectileUtil#getHitEntitiesAlong}, and brush-like items use
 * {@link ProjectileUtil#getHitResultOnViewVector}. Both bypass the
 * {@code LocalPlayer} pick path, so they need the same gravity-frame samples to
 * stay aligned with the rendered crosshair. The helpers return vanilla values
 * for non-player entities and for vanilla gravity.</p>
 */
@Mixin(ProjectileUtil.class)
public abstract class ProjectileUtilPickingMixin {
    private static final String GET_HIT_ENTITIES_ALONG =
            "getHitEntitiesAlong(Lnet/minecraft/world/entity/Entity;"
                    + "Lnet/minecraft/world/item/component/AttackRange;"
                    + "Ljava/util/function/Predicate;"
                    + "Lnet/minecraft/world/level/ClipContext$Block;)"
                    + "Lcom/mojang/datafixers/util/Either;";

    @Redirect(
            method = GET_HIT_ENTITIES_ALONG,
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;getHeadLookAngle()Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 crythst$attackHeadLook(Entity attacker) {
        return PlayerGravity.headLookVector(attacker);
    }

    @Redirect(
            method = GET_HIT_ENTITIES_ALONG,
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;getEyePosition()Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 crythst$attackEyePosition(Entity attacker) {
        return PlayerGravity.eyePosition(attacker, 1.0F);
    }

    @Redirect(
            method = "getHitResultOnViewVector",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;getViewVector(F)Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 crythst$viewVectorEyeRay(Entity source, float partialTicks) {
        return PlayerGravity.viewVector(source, partialTicks);
    }

    @Redirect(
            method = "getHitResultOnViewVector",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;getEyePosition()Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 crythst$viewVectorOrigin(Entity source) {
        return PlayerGravity.eyePosition(source, 1.0F);
    }
}
