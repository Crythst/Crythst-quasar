package io.mikaple.crythst.mixin.client;

import io.mikaple.crythst.client.render.portal.PortalCrossingController;
import io.mikaple.crythst.client.render.portal.PortalViewSettle;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
public abstract class PortalTraversalCameraMixin {
    /**
     * Crosses on the frame the interpolated eye passes the plane instead of
     * waiting for the end-of-tick body-centre sweep, so the camera never renders
     * the world behind an opening it has already gone through.
     */
    @Inject(method = "update", at = @At("HEAD"))
    private void crythst$crossOnTheWayThrough(DeltaTracker deltaTracker, CallbackInfo ci) {
        final Camera camera = (Camera) (Object) this;
        final Minecraft minecraft = Minecraft.getInstance();
        final LocalPlayer player = minecraft.player;
        if (camera != minecraft.gameRenderer.mainCamera() || player == null) {
            return;
        }
        // The pose of the frame being rendered becomes the start of a hand-over
        // if the eye crosses the plane during this frame.
        PortalViewSettle.remember(camera.rotation());
        final float partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
        final Vec3 eye = player.getEyePosition(partialTick);
        PortalCrossingController.frame(player, eye);
    }
}
