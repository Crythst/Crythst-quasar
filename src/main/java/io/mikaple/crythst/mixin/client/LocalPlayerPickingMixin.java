package io.mikaple.crythst.mixin.client;

import io.mikaple.crythst.integration.minecraft.PlayerGravity;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Makes vanilla client picking use the gravity-frame eye and look vectors.
 *
 * <p>{@code Minecraft.pick} delegates to
 * {@link LocalPlayer#raycastHitResult(float, Entity)}, whose private static
 * {@code pick} helper and {@link Entity#pick(double, float, boolean)} both
 * sample {@link Entity#getEyePosition(float)} and
 * {@link Entity#getViewVector(float)}. Those are world-up values, so under
 * sideways gravity the crosshair ray started below/beside the rendered camera
 * and pointed along a different direction.</p>
 *
 * <p>The redirects are deliberately scoped to the picking call sites instead of
 * overriding {@code Entity.getEyePosition}/{@code getViewVector} globally:
 * {@code CameraGravityMixin} already applies the same rotation to the rendered
 * camera, and a global override would rotate every other consumer twice.</p>
 */
@Mixin(LocalPlayer.class)
public abstract class LocalPlayerPickingMixin {
    @Redirect(
            method = "pick",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;getEyePosition(F)Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 crythst$pickEyePosition(Entity cameraEntity, float partialTicks) {
        return PlayerGravity.eyePosition(cameraEntity, partialTicks);
    }

    @Redirect(
            method = "pick",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;getViewVector(F)Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 crythst$pickViewVector(Entity cameraEntity, float partialTicks) {
        return PlayerGravity.viewVector(cameraEntity, partialTicks);
    }

    @Redirect(
            method = "raycastHitResult",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;getEyePosition(F)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 crythst$attackRangeEyePosition(Entity cameraEntity, float partialTicks) {
        return PlayerGravity.eyePosition(cameraEntity, partialTicks);
    }
}
