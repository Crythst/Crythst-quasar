package io.mikaple.crythst.mixin.client;

import io.mikaple.crythst.Crythst;
import io.mikaple.crythst.client.render.portal.PortalCrossingController;
import io.mikaple.crythst.client.render.portal.PortalRenderManager;
import io.mikaple.crythst.client.render.portal.PortalViewSettle;
import io.mikaple.crythst.integration.minecraft.PlayerGravity;
import io.mikaple.crythst.physics.portal.PortalTransform;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Applies {@link PortalViewSettle}: after a crossing the camera keeps the pose it
 * had and eases onto the pose vanilla computed, over a fixed time.
 *
 * <p>Yaw and pitch cannot carry roll, so vanilla renders every frame with world
 * up; a crossing between differently oriented openings would otherwise level the
 * picture the instant it happens, and the aim adjustment the roll-avoidance search
 * makes would arrive as a one-frame jerk. Replacing {@code state.orientation} with
 * the blend removes both: the first frame after the crossing is exactly the
 * pre-crossing view, and every crossing takes the same visible time.</p>
 *
 * <p>The blend target is the orientation vanilla computed for this very frame, so
 * mouse input during the hand-over is included rather than fought. The blend start
 * is sampled by {@code PortalTraversalCameraMixin} from the camera pose of the
 * last rendered frame. Directional gravity already owns the camera's up vector
 * (see {@code CameraGravityMixin}, which injects at the same point), and the portal
 * destination extraction temporarily re-aims the real camera, so both cases are
 * skipped.</p>
 */
@Mixin(Camera.class)
public abstract class PortalViewSettleMixin {
    @Inject(method = "extractRenderState", at = @At("RETURN"))
    private void crythst$handOverTheView(CameraRenderState state,
                                         DeltaTracker deltaTracker,
                                         CallbackInfo ci) {
        if (PortalRenderManager.isDestinationExtracting()) {
            return;
        }
        final Minecraft minecraft = Minecraft.getInstance();
        final LocalPlayer player = minecraft.player;
        if (player == null) {
            return;
        }
        // With directional gravity the gravity frame defines the camera's up;
        // a portal hand-over on top of it would fight that frame.
        if (PlayerGravity.hasDirectionalGravity(player)) {
            return;
        }
        final Entity cameraEntity = ((Camera) (Object) this).entity();
        if (cameraEntity != null && cameraEntity != player) {
            return;
        }
        final PortalViewSettle settle = PortalViewSettle.current();
        if (settle == null) {
            return;
        }
        final Quaternionf vanillaOrientation = new Quaternionf(((Camera) (Object) this).rotation());
        final Quaternionf blended = settle.orientation(System.nanoTime(),
                vanillaOrientation, new Quaternionf());
        if (blended == null) {
            return;
        }
        if (Boolean.getBoolean("crythst.portal.trace") && settle.frames() <= 24) {
            traceHandOver(settle, blended, vanillaOrientation, state);
        }
        state.orientation.set(blended);

        // The view direction is no longer exactly vanilla's, so the view matrix
        // and the culling frustum have to follow the blended orientation.
        final Quaternionf conjugate = state.orientation.conjugate(new Quaternionf());
        state.viewRotationMatrix.rotation(conjugate);
        if (state.cullFrustum != null) {
            final Frustum frustum = new Frustum(state.viewRotationMatrix, state.projectionMatrix);
            frustum.prepare(state.pos.x, state.pos.y, state.pos.z);
            state.cullFrustum.set(frustum);
        }
    }

    @Unique
    private static void traceHandOver(PortalViewSettle settle, Quaternionf blended,
                                      Quaternionf vanilla, CameraRenderState state) {
        final float[] viewed = PortalTransform.yawPitch(direction(blended));
        final float[] vanillaView = PortalTransform.yawPitch(direction(vanilla));
        Crythst.LOGGER.info("Crythst portal hand-over frame {}: progress={} angle={}deg "
                        + "view=({}, {}) vanilla=({}, {}) cam=({}, {}, {})",
                settle.frames(), fmt(settle.progress(System.nanoTime())),
                fmt(Math.toDegrees(settle.angle())),
                fmt(viewed[0]), fmt(viewed[1]), fmt(vanillaView[0]), fmt(vanillaView[1]),
                fmt(state.pos.x), fmt(state.pos.y), fmt(state.pos.z));
    }

    @Unique
    private static org.joml.Vector3d direction(Quaternionf orientation) {
        final Vector3f forward = orientation.transform(new Vector3f(0.0f, 0.0f, -1.0f), new Vector3f());
        return new org.joml.Vector3d(forward.x, forward.y, forward.z);
    }

    @Unique
    private static String fmt(double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }
}
