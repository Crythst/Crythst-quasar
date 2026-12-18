package io.mikaple.crythst.mixin.client;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import io.mikaple.crythst.client.render.RenderFrameClock;
import io.mikaple.crythst.client.render.portal.PortalRenderManager;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Options;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.debug.DebugRenderer;
import net.minecraft.client.renderer.debug.GameTestBlockHighlightRenderer;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.state.level.ParticlesRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Extracts portal destination states after the main camera's state is complete.
 *
 * <p>Running at {@code RETURN} is important: the main {@code LevelRenderState}
 * and the main visible-section list are fully populated, so each destination is
 * extracted into its own {@code LevelRenderState} without consuming the resets
 * or chunk-delta sets that belong to the main extraction. The nested extraction
 * is guarded by {@link PortalRenderManager#isDestinationExtracting()}.</p>
 */
@Mixin(LevelExtractor.class)
public abstract class PortalCaptureMixin {
    /**
     * Captures one render-frame timestamp before the main extraction and the
     * portal destination extraction sample structure poses. A nested portal
     * extraction re-enters {@code extract} and must keep the outer frame time.
     */
    @Inject(method = "extract", at = @At("HEAD"))
    private void crythst$beginRenderFrame(DeltaTracker deltaTracker, Camera camera,
                                          float worldPartialTicks, CallbackInfo ci) {
        if (!PortalRenderManager.isDestinationExtracting()) {
            RenderFrameClock.beginFrame();
        }
    }

    @Inject(method = "extract", at = @At("RETURN"))
    private void crythst$extractPortalDestinations(DeltaTracker deltaTracker, Camera camera,
                                                   float worldPartialTicks, CallbackInfo ci) {
        PortalRenderManager.onExtractEnd(camera, deltaTracker, worldPartialTicks);
    }

    // The portal temporarily sets a captured frustum to keep vanilla from
    // replacing its visible sections. Vanilla debug rendering would draw that
    // frustum as coloured polygons in the main view's gizmo collection.
    @WrapWithCondition(method = "extract", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/debug/DebugRenderer;emitGizmos(Lnet/minecraft/client/renderer/culling/Frustum;DDDF)V"))
    private boolean crythst$emitMainDebugGizmos(DebugRenderer renderer, Frustum frustum,
                                              double x, double y, double z, float partialTick) {
        return !PortalRenderManager.isDestinationExtracting();
    }

    @WrapWithCondition(method = "extract", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/debug/GameTestBlockHighlightRenderer;emitGizmos()V"))
    private boolean crythst$emitMainGameTestGizmos(GameTestBlockHighlightRenderer renderer) {
        return !PortalRenderManager.isDestinationExtracting();
    }

    @WrapWithCondition(method = "extract", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/extract/LevelExtractor;extractGizmos()V"))
    private boolean crythst$collectMainGizmos(LevelExtractor extractor) {
        return !PortalRenderManager.isDestinationExtracting();
    }

    @WrapWithCondition(method = "extract", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientChunkCache;flipUpdateTrackingSets()V"))
    private boolean crythst$preserveMainChunkUpdates(ClientChunkCache cache) {
        // The main render state still references the previous sets. Rotating
        // again would clear them before the main frame can apply its updates.
        return !PortalRenderManager.isDestinationExtracting();
    }

    // The destination view never uses the local player state, selection
    // outline or block-breaking overlay, so skip those extraction phases.
    @WrapWithCondition(method = "extract", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/extract/LevelExtractor;extractPlayerState("
                    + "Lnet/minecraft/client/Camera;Lnet/minecraft/client/DeltaTracker;F"
                    + "Lnet/minecraft/client/renderer/state/level/PlayerRenderState;)V"))
    private boolean crythst$skipPortalPlayerState(LevelExtractor extractor, Camera camera,
                                                  DeltaTracker deltaTracker, float partialTick,
                                                  PlayerRenderState playerState) {
        return !PortalRenderManager.isDestinationExtracting();
    }

    @WrapWithCondition(method = "extract", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/extract/LevelExtractor;extractBlockOutline("
                    + "Lnet/minecraft/client/Camera;"
                    + "Lnet/minecraft/client/renderer/state/level/LevelRenderState;)V"))
    private boolean crythst$skipPortalBlockOutline(LevelExtractor extractor, Camera camera,
                                                   LevelRenderState state) {
        return !PortalRenderManager.isDestinationExtracting();
    }

    @WrapWithCondition(method = "extract", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/extract/LevelExtractor;extractBlockDestroyAnimation("
                    + "Lnet/minecraft/client/Camera;"
                    + "Lnet/minecraft/client/renderer/state/level/LevelRenderState;)V"))
    private boolean crythst$skipPortalBlockDestroyAnimation(LevelExtractor extractor,
                                                            Camera camera,
                                                            LevelRenderState state) {
        return !PortalRenderManager.isDestinationExtracting();
    }

    /**
     * QuadParticleGroup owns one persistent QuadParticleRenderState and appends
     * to it every extraction. A nested portal extraction would append the
     * destination-visible particles to the main frame's state, so the portal and
     * the main view copy each other's effects. Skip portal particles entirely.
     */
    @WrapWithCondition(method = "extract", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/particle/ParticleEngine;extract("
                    + "Lnet/minecraft/client/renderer/state/level/ParticlesRenderState;"
                    + "Lnet/minecraft/client/renderer/culling/Frustum;"
                    + "Lnet/minecraft/client/Camera;F)V"))
    private boolean crythst$skipPortalParticles(ParticleEngine engine,
                                                ParticlesRenderState particles,
                                                Frustum frustum, Camera camera,
                                                float partialTick) {
        return !PortalRenderManager.isDestinationExtracting();
    }

    @WrapWithCondition(method = "extract", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;invalidateCompiledGeometry("
                    + "Lnet/minecraft/client/multiplayer/ClientLevel;"
                    + "Lnet/minecraft/client/Options;Lnet/minecraft/client/Camera;"
                    + "Lnet/minecraft/client/color/block/BlockColors;)V"))
    private boolean crythst$skipPortalGeometryInvalidation(LevelRenderer renderer,
                                                           ClientLevel level, Options options,
                                                           Camera camera, BlockColors blockColors) {
        return !PortalRenderManager.isDestinationExtracting();
    }

    @WrapWithCondition(method = "extract", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;resetLevelRenderData()V"))
    private boolean crythst$skipPortalLevelReset(LevelRenderer renderer) {
        return !PortalRenderManager.isDestinationExtracting();
    }
}
