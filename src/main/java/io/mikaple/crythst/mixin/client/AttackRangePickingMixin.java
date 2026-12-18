package io.mikaple.crythst.mixin.client;

import io.mikaple.crythst.integration.minecraft.PlayerGravity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Keeps 26.4.1's {@code attack_range} component picking in the gravity frame.
 *
 * <p>When the held item declares an attack range, {@code LocalPlayer} asks
 * {@link AttackRange#getClosesetHit} before the normal pick path. That method
 * samples the attacker's eye and head look directly, so without these redirects
 * a gravity-rotated camera would still attack along the vanilla ray.</p>
 */
@Mixin(AttackRange.class)
public abstract class AttackRangePickingMixin {
    @Redirect(
            method = "getClosesetHit",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;getEyePosition(F)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 crythst$attackEyePosition(Entity attacker, float partialTicks) {
        return PlayerGravity.eyePosition(attacker, partialTicks);
    }

    @Redirect(
            method = "getClosesetHit",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;getHeadLookAngle()Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 crythst$attackHeadLook(Entity attacker) {
        return PlayerGravity.headLookVector(attacker);
    }

    @Redirect(
            method = "isInRange(Lnet/minecraft/world/entity/LivingEntity;"
                    + "Ljava/util/function/ToDoubleFunction;D)Z",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/LivingEntity;getEyePosition()Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 crythst$rangeCheckEye(LivingEntity attacker) {
        return PlayerGravity.eyePosition(attacker, 1.0F);
    }
}
