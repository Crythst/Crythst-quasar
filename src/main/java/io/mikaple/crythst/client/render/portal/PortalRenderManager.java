package io.mikaple.crythst.client.render.portal;

import com.mojang.blaze3d.framegraph.FrameGraphBuilder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.resource.ResourceHandle;
import com.mojang.blaze3d.systems.RenderSystem;
import io.mikaple.crythst.Crythst;
import io.mikaple.crythst.client.render.RenderApiClient;
import io.mikaple.crythst.client.render.RenderFrameClock;
import io.mikaple.crythst.physics.portal.PortalPlane;
import io.mikaple.crythst.physics.portal.PortalShape;
import io.mikaple.crythst.physics.portal.PortalSnapshot;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector2dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Portal frame orchestration for the same-frame destination pass.
 *
 * <p>At the end of {@code LevelExtractor.extract}, every visible linked portal
 * gets its own destination {@link LevelRenderState} extracted by
 * {@link PortalVisibility}. At the end of {@code LevelRenderer.addMainPass}, a
 * framegraph pass that reads/writes the <em>main</em> colour+depth handle is
 * added. {@link PortalRenderPass} then rasterizes the destination world into
 * that same framebuffer, masks it to the opening polygon, and composites the
 * previous main pixels back outside the mask.</p>
 *
 * <p>No per-portal colour texture exists on the default path. The only
 * temporary attachments are one mask + one colour/depth snapshot per recursion
 * layer, used to implement the RenderPearl mask equivalent because the public
 * {@code DepthStencilState} exposes no stencil operations.</p>
 */
public final class PortalRenderManager {
    private static final PortalRenderManager INSTANCE = new PortalRenderManager();

    private final PortalVisibility visibility = new PortalVisibility();
    private final PortalRenderPass pass = new PortalRenderPass();
    private final PortalCaptureScheduler captureScheduler = new PortalCaptureScheduler(
            PortalCaptureSettings.BASE_INTERVAL_NANOS,
            PortalCaptureSettings.MAX_INTERVAL_NANOS,
            PortalCaptureSettings.IDLE_REFRESH_NANOS);
    /** Lazily created on the render thread; dedicated per-frame section storage. */
    private PortalChunkSections chunkSections;
    /**
     * Last destination extraction that was ready, per portal.
     *
     * <p>A portal whose destination sections have not finished compiling used
     * to be dropped for that frame, which showed the entry world through the
     * opening for a frame and read as the image blinking on and off. Reusing the
     * last ready extraction keeps the destination image on screen while the
     * section meshes catch up.</p>
     */
    private final Map<UUID, CachedDestination> lastReady = new HashMap<>();

    private volatile boolean registered;
    private volatile boolean destinationExtracting;
    private volatile List<PortalRenderData> layers = List.of();
    private volatile int lastSectionCount;
    private volatile int lastVisiblePortals;
    private volatile int lastMaxLayer;
    private volatile double lastExtractMillis;
    private volatile double lastPassMillis;
    private long lastExtractStartNanos;
    /** Shared render-frame timestamp used for portal pose sampling this frame. */
    private long lastExtractFrameNanos;
    private long lastSuccessfulExtractNanos;
    private Vec3 lastCameraPosition;
    private float lastCameraYaw;
    private float lastCameraPitch;
    private long lastPortalSignature;
    private static volatile PortalRenderStats stats = PortalRenderStats.EMPTY;

    /** A destination extraction held over from an earlier frame. */
    private record CachedDestination(PortalVisibility.Result result, long nanos,
                                     PortalViewCacheKey key) {
    }

    private PortalRenderManager() {
    }

    public static void register() {
        INSTANCE.registerInternal();
    }

    public static boolean isDestinationExtracting() {
        return INSTANCE.destinationExtracting;
    }

    /**
     * Statistics for the most recent frame, for the {@code crythst:portal_stats}
     * F3 entry. Never allocates unless the caller reads it.
     */
    public static PortalRenderStats stats() {
        return stats;
    }

    /** Legacy name used by older portal hooks. */
    public static boolean isCapturing() {
        return INSTANCE.destinationExtracting;
    }

    /**
     * Legacy diagnostics probe. The default path has no per-portal texture, so
     * there is no view target to compare.
     */
    static boolean textureViewMatches(UUID portalId) {
        return false;
    }

    static void beginDestinationExtraction() {
        INSTANCE.destinationExtracting = true;
        RenderApiClient.beginNestedRender();
    }

    static void endDestinationExtraction() {
        INSTANCE.destinationExtracting = false;
        RenderApiClient.endNestedRender();
    }

    public static void onExtractEnd(Camera camera, DeltaTracker deltaTracker, float partialTick) {
        if (INSTANCE.destinationExtracting || !PortalCaptureSettings.RENDER_ENABLED
                || !PortalCaptureSettings.STENCIL_PATH
                || PortalCaptureSettings.OFFSCREEN_FALLBACK) {
            return;
        }
        try {
            INSTANCE.extractFrame(camera, deltaTracker, partialTick);
        } catch (Throwable error) {
            // Extraction runs inside LevelExtractor.extract. Never let one bad
            // portal definition take down the main frame; drop the whole cache
            // so addFramePass cannot consume a half-built previous frame.
            INSTANCE.layers = List.of();
            INSTANCE.publishExtract(0, 0, 0);
            PortalRenderDiagnostics.failure(
                    "Crythst portal extraction failed; skipping frame", error);
        }
    }

    /**
     * Called after vanilla's {@code addMainPass} has created the main handle.
     * The portal pass is ordered after it by declaring a read/write dependency
     * on the same resource handle.
     */
    public static ResourceHandle<RenderTarget> addFramePass(FrameGraphBuilder frame,
                                                            ResourceHandle<RenderTarget> main) {
        if (frame == null || main == null || !PortalCaptureSettings.RENDER_ENABLED
                || !PortalCaptureSettings.STENCIL_PATH
                || PortalCaptureSettings.OFFSCREEN_FALLBACK) {
            return main;
        }
        final List<PortalRenderData> data = INSTANCE.layers;
        if (data.isEmpty()) {
            return main;
        }
        final long passStart = System.nanoTime();
        final ResourceHandle<RenderTarget> result = INSTANCE.pass.addPass(frame, main, data);
        INSTANCE.lastPassMillis = (System.nanoTime() - passStart) / 1.0e6;
        stats = stats.withPassMillis(INSTANCE.lastPassMillis, System.nanoTime());
        return result;
    }

    private void registerInternal() {
        if (registered) {
            return;
        }
        registered = true;
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> close());
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                Identifier.fromNamespaceAndPath(Crythst.MOD_ID, "portal_clouds"),
                (ResourceManagerReloadListener) resources -> pass.invalidateCloudTextures());
    }

    private void extractFrame(Camera camera, DeltaTracker deltaTracker, float partialTick) {
        lastExtractStartNanos = System.nanoTime();
        lastExtractFrameNanos = RenderFrameClock.frameNanos();
        final Minecraft minecraft = Minecraft.getInstance();
        final ClientLevel level = minecraft.level;
        final GameRenderer gameRenderer = minecraft.gameRenderer;
        final LevelRenderer levelRenderer = minecraft.levelRenderer;
        final LevelRenderState mainState = gameRenderer.gameRenderState().levelRenderState;
        if (level == null || camera == null || camera != gameRenderer.mainCamera()
                || mainState == null || mainState.cameraRenderState == null
                || mainState.cameraRenderState.pos == null) {
            layers = List.of();
            publishExtract(0, 0, 0);
            return;
        }
        final CameraRenderState mainCamera = mainState.cameraRenderState;
        final long portalRevision = PortalClientCache.revision();
        final List<PortalSnapshot> snapshots =
                PortalClientCache.effective(lastExtractFrameNanos);
        if (snapshots.isEmpty()) {
            layers = List.of();
            lastVisiblePortals = 0;
            lastSectionCount = 0;
            publishExtract(0, 0, 0);
            return;
        }

        final RenderTarget mainTarget = gameRenderer.mainRenderTarget();
        if (mainTarget == null || mainTarget.width <= 0 || mainTarget.height <= 0) {
            layers = List.of();
            publishExtract(0, 0, 0);
            return;
        }
        final int width = mainTarget.width;
        final int height = mainTarget.height;
        if (chunkSections == null) {
            chunkSections = new PortalChunkSections();
        }
        // One ring rotation per main extraction. Keeping this storage separate
        // from RenderSystem.getDynamicUniforms() avoids fighting the main
        // pass's mapped/instanced Chunk Sections UBO and its resize log spam.
        chunkSections.beginFrame();
        final OptionsRenderState options = gameRenderer.gameRenderState().optionsRenderState;
        final var blockAtlas = minecraft.getTextureManager()
                .getTexture(TextureAtlas.LOCATION_BLOCKS).textureView();
        final int atlasWidth = blockAtlas.getWidth(0);
        final int atlasHeight = blockAtlas.getHeight(0);
        final Vector3d cameraPosition = new Vector3d(
                mainCamera.pos.x, mainCamera.pos.y, mainCamera.pos.z);

        final List<PortalSnapshot> roots = new ArrayList<>();
        for (PortalSnapshot portal : snapshots) {
            if (!portal.dimension().equals(level.dimension())
                    || !portal.viewableIn(level.dimension())) {
                continue;
            }
            if (!isVisible(mainCamera, portal)) {
                traceBlind(portal, cameraPosition, "not visible");
                continue;
            }
            roots.add(portal);
        }
        roots.sort(Comparator.comparingDouble(
                portal -> portal.plane().distanceSquared(cameraPosition)));

        final long now = lastExtractFrameNanos;
        final long imageAge = lastSuccessfulExtractNanos == 0L
                ? Long.MAX_VALUE : Math.max(0L, now - lastSuccessfulExtractNanos);
        final boolean poseDirty = cameraOrPortalPoseChanged(mainCamera, roots);
        if (!layers.isEmpty() && !captureScheduler.due(now, poseDirty, imageAge)) {
            // Nothing that affects the portal image moved. Reusing the previous
            // frame skips one full LevelRenderState extraction and section scan
            // while the destination entities/weather refresh at the idle rate.
            return;
        }
        captureScheduler.markAttempt(now);

        final List<PortalRenderData> extracted = new ArrayList<>();
        final Set<UUID> rendered = new HashSet<>();
        int sectionCount = 0;
        int rootsRendered = 0;
        for (PortalSnapshot portal : roots) {
            if (rootsRendered >= PortalCaptureSettings.MAX_PORTALS_PER_ROUND) {
                break;
            }
            final PortalViewCamera.Result cameraResult = PortalViewCamera.build(
                    portal, mainCamera, mainState,
                    gameRenderer.gameRenderState().optionsRenderState);
            if (cameraResult.camera() == null) {
                PortalRenderDiagnostics.skipped(portal, cameraResult.failureReason());
                traceBlind(portal, cameraPosition, "no portal camera: " + cameraResult.failureReason());
                continue;
            }
            final PortalViewCamera view = cameraResult.camera();
            final PortalVisibility.Result extractedState = visibility.extract(
                    minecraft, camera, deltaTracker, partialTick, levelRenderer, view, level);
            final PortalVisibility.Result destination;
            if (extractedState.ready()) {
                destination = extractedState;
                lastReady.put(portal.id(), new CachedDestination(
                        extractedState, lastExtractFrameNanos,
                        PortalViewCacheKey.of(portal, mainCamera.pos.x, mainCamera.pos.y,
                                mainCamera.pos.z, mainCamera.yRot, mainCamera.xRot,
                                portalRevision)));
            } else {
                destination = reusable(portal, extractedState.failureReason(),
                        mainCamera, portalRevision);
                if (destination == null) {
                    traceBlind(portal, cameraPosition,
                            "no destination: " + extractedState.failureReason());
                    continue;
                }
            }

            final PortalMaskGeometry.Mask mask = PortalMaskGeometry.build(
                    portal.shape(), view.mainViewProjection(),
                    new Vector3d(mainCamera.pos.x, mainCamera.pos.y, mainCamera.pos.z),
                    width, height);
            if (mask.isEmpty()) {
                traceBlind(portal, cameraPosition, "mask empty");
                continue;
            }
            final ChunkSectionsToRender chunkRender = chunkSections.prepare(
                    levelRenderer.sectionRenderDispatcher(), view.viewRotation(),
                    destination.sections(), atlasWidth, atlasHeight, options);
            extracted.add(new PortalRenderData(portal, view, destination.state(), destination.hitboxes(),
                    destination.sections(), new Matrix4f(view.mainViewProjection()),
                    mainCamera.pos, mask, chunkRender, 1, 0,
                    destination.sectionCount()));
            rendered.add(portal.id());
            sectionCount += destination.sectionCount();
            rootsRendered++;

            if (PortalCaptureSettings.MAX_RECURSION <= 1) {
                continue;
            }
            final PortalRenderData child = extractChild(
                    minecraft, camera, deltaTracker, partialTick, level, levelRenderer,
                    gameRenderer, portal, view, destination, rendered, width, height,
                    atlasWidth, atlasHeight, options);
            if (child != null) {
                extracted.add(child);
                sectionCount += child.sectionCount();
                rendered.add(child.portal().id());
            }
        }

        if (!extracted.isEmpty()) {
            // Grow the shared sequential index buffer during extraction, before
            // any pass is recorded, instead of mid-framegraph.
            RenderSystem.resizeAllAutoStorageIndexBuffers();
        }
        layers = List.copyOf(extracted);
        pruneReady();
        lastVisiblePortals = rootsRendered;
        lastSectionCount = sectionCount;
        int maxLayer = 0;
        for (PortalRenderData data : extracted) {
            maxLayer = Math.max(maxLayer, data.layer());
        }
        publishExtract(rootsRendered, maxLayer, sectionCount);
        lastSuccessfulExtractNanos = now;
        if (PortalCaptureSettings.TRACE) {
            PortalRenderDiagnostics.round(lastVisiblePortals, lastSectionCount, 0.0,
                    (System.nanoTime() - lastExtractStartNanos) / 1.0e6, 0L);
        }
    }

    /**
     * Publishes the per-frame counters for the F3 stats entry.
     *
     * @param portals    root portals rendered this frame
     * @param maxLayer   deepest recursion layer rendered
     * @param sections   chunk sections extracted for all layers
     */
    /**
     * True when the main camera or any visible portal plane moved enough to
     * invalidate the previous destination image. The comparison is deliberately
     * tight: a moving camera must never reuse a stale destination.
     */
    private boolean cameraOrPortalPoseChanged(CameraRenderState camera,
                                              List<PortalSnapshot> roots) {
        final long signature = portalSignature(roots);
        final boolean changed = lastCameraPosition == null
                || camera.pos.distanceToSqr(lastCameraPosition)
                        > PortalCaptureSettings.REUSE_DISTANCE_SQUARED
                || Math.abs(camera.yRot - lastCameraYaw)
                        > PortalCaptureSettings.REUSE_ANGLE_DEGREES
                || Math.abs(camera.xRot - lastCameraPitch)
                        > PortalCaptureSettings.REUSE_ANGLE_DEGREES
                || signature != lastPortalSignature;
        if (!changed) {
            return false;
        }
        lastCameraPosition = camera.pos;
        lastCameraYaw = camera.yRot;
        lastCameraPitch = camera.xRot;
        lastPortalSignature = signature;
        return true;
    }

    /**
     * Structural signature for moving carriers and edited portal lists. It
     * covers everything that changes the extracted destination view: both
     * planes (including right/up basis), both shape outlines, the link and the
     * destination plane/shape.
     */
    static long portalSignature(List<PortalSnapshot> portals) {
        long hash = 0x9E3779B97F4A7C15L;
        for (PortalSnapshot portal : portals) {
            hash = mixUuid(hash, portal.id());
            hash = mixUuid(hash, portal.linkedPortalId());
            hash = mixPlane(hash, portal.plane());
            hash = mixShape(hash, portal.shape());
            hash = mixPlane(hash, portal.destinationPlane());
            hash = mixShape(hash, portal.destinationShape());
        }
        return hash;
    }

    private static long mixUuid(long hash, UUID id) {
        if (id == null) {
            return 31L * hash;
        }
        hash = 31L * hash + id.getMostSignificantBits();
        hash = 31L * hash + id.getLeastSignificantBits();
        return hash;
    }

    private static long mixShape(long hash, PortalShape shape) {
        if (shape == null) {
            return 31L * hash;
        }
        final List<Vector2dc> outline = List.copyOf(shape.outline());
        hash = 31L * hash + outline.size();
        for (Vector2dc point : outline) {
            hash = 31L * hash + Double.doubleToLongBits(point.x());
            hash = 31L * hash + Double.doubleToLongBits(point.y());
        }
        return hash;
    }

    private static long mixPlane(long hash, PortalPlane plane) {
        if (plane == null) {
            return 31L * hash;
        }
        final Vector3d origin = plane.origin();
        final Vector3d normal = plane.normal();
        final Vector3d right = plane.right();
        final Vector3d up = plane.up();
        hash = 31L * hash + Double.doubleToLongBits(origin.x);
        hash = 31L * hash + Double.doubleToLongBits(origin.y);
        hash = 31L * hash + Double.doubleToLongBits(origin.z);
        hash = 31L * hash + Double.doubleToLongBits(normal.x);
        hash = 31L * hash + Double.doubleToLongBits(normal.y);
        hash = 31L * hash + Double.doubleToLongBits(normal.z);
        hash = 31L * hash + Double.doubleToLongBits(right.x);
        hash = 31L * hash + Double.doubleToLongBits(right.y);
        hash = 31L * hash + Double.doubleToLongBits(right.z);
        hash = 31L * hash + Double.doubleToLongBits(up.x);
        hash = 31L * hash + Double.doubleToLongBits(up.y);
        hash = 31L * hash + Double.doubleToLongBits(up.z);
        hash = 31L * hash + Double.doubleToLongBits(plane.width());
        hash = 31L * hash + Double.doubleToLongBits(plane.height());
        return hash;
    }

    private void publishExtract(int portals, int maxLayer, int sections) {
        final long now = System.nanoTime();
        lastExtractMillis = (now - lastExtractStartNanos) / 1.0e6;
        stats = new PortalRenderStats(portals, maxLayer, sections,
                lastExtractMillis, lastPassMillis, now);
    }

    /**
     * Returns the last ready destination extraction for a portal when this
     * frame's extraction failed but the previous one is still fresh enough.
     *
     * <p>Section meshes compile asynchronously, so a portal that just came into
     * view fails extraction for the first frame or two. Dropping the opening for
     * those frames is what made the destination image blink: the same pixels
     * showed the entry world instead. Reusing the previous extraction keeps the
     * image on screen while the meshes catch up; after
     * {@link PortalCaptureSettings#MAX_INTERVAL_NANOS} the entry is dropped so a
     * portal that really lost its destination stops being drawn.</p>
     */
    private PortalVisibility.Result reusable(PortalSnapshot portal, String reason,
                                             CameraRenderState mainCamera,
                                             long portalRevision) {
        final CachedDestination cached = lastReady.get(portal.id());
        if (cached == null) {
            PortalRenderDiagnostics.skipped(portal, reason);
            return null;
        }
        final long age = lastExtractFrameNanos - cached.nanos();
        if (age < 0L || age > PortalCaptureSettings.MAX_INTERVAL_NANOS
                || !cached.key().matches(portal,
                mainCamera.pos.x, mainCamera.pos.y, mainCamera.pos.z,
                mainCamera.yRot, mainCamera.xRot, portalRevision)) {
            lastReady.remove(portal.id());
            PortalRenderDiagnostics.skipped(portal, reason);
            return null;
        }
        traceReuse(portal, reason, age);
        return cached.result();
    }

    private static long lastReuseLogNanos = -1_000_000_000L;

    /**
     * Notes a portal that was dropped this frame while the eye is close enough
     * that the opening should still be on screen.
     *
     * <p>Dropping the opening is exactly what shows the entry world through the
     * doorway for a frame or two, so these lines make that window visible in the
     * log instead of leaving it to guesswork.</p>
     */
    private static void traceBlind(PortalSnapshot portal, Vector3d eye, String reason) {
        if (!PortalCaptureSettings.TRACE || portal.plane() == null) {
            return;
        }
        final double signed = portal.plane().signedDistance(eye);
        if (Math.abs(signed) > BLIND_TRACE_DISTANCE) {
            return;
        }
        Crythst.LOGGER.info("Crythst portal '{}' not drawn {}m from the plane: {}",
                portal.name(), String.format(Locale.ROOT, "%.2f", signed), reason);
    }

    private static final double BLIND_TRACE_DISTANCE = 2.5;

    /**
     * Rate-limited (max one per second) note that a frame was served from the
     * reuse cache. Useful when comparing a windowed run against a fullscreen
     * one: it separates "the destination extraction keeps failing" from
     * "the destination content itself is unstable".
     */
    private static void traceReuse(PortalSnapshot portal, String reason, long ageNanos) {
        if (!PortalCaptureSettings.TRACE) {
            return;
        }
        final long now = System.nanoTime();
        if (now - lastReuseLogNanos < 1_000_000_000L) {
            return;
        }
        lastReuseLogNanos = now;
        Crythst.LOGGER.info("Crythst portal '{}' reuses a destination pass {}ms old ({})",
                portal.name(), ageNanos / 1_000_000L, reason);
    }

    /**
     * Drops cached extractions that are no longer fresh, so removed portals do
     * not keep a destination state alive.
     */
    private void pruneReady() {
        lastReady.values().removeIf(
                cached -> lastExtractFrameNanos - cached.nanos()
                        > PortalCaptureSettings.MAX_INTERVAL_NANOS);
    }

    private PortalRenderData extractChild(Minecraft minecraft, Camera camera,
                                          DeltaTracker deltaTracker, float partialTick,
                                          ClientLevel level, LevelRenderer levelRenderer,
                                          GameRenderer gameRenderer, PortalSnapshot parent,
                                          PortalViewCamera parentView,
                                          PortalVisibility.Result parentState,
                                          Set<UUID> rendered, int width, int height,
                                          int atlasWidth, int atlasHeight,
                                          OptionsRenderState options) {
        final CameraRenderState parentCamera = parentState.state().cameraRenderState;
        final List<PortalSnapshot> candidates = new ArrayList<>();
        final Vector3d parentPosition = new Vector3d(
                parentCamera.pos.x, parentCamera.pos.y, parentCamera.pos.z);
        final Set<UUID> ancestors = Set.of(parent.id());
        for (PortalSnapshot portal : PortalClientCache.effective(lastExtractFrameNanos)) {
            if (rendered.contains(portal.id())
                    || !portal.dimension().equals(level.dimension())
                    || !portal.viewableIn(level.dimension())) {
                continue;
            }
            if (PortalRecursion.nextLayer(1, PortalCaptureSettings.MAX_RECURSION,
                    portal.id(), ancestors, parent.linkedPortalId()) == 0) {
                continue;
            }
            if (!isVisible(parentCamera, portal)) {
                continue;
            }
            candidates.add(portal);
        }
        candidates.sort(Comparator.comparingDouble(
                portal -> portal.plane().distanceSquared(parentPosition)));
        for (PortalSnapshot child : candidates) {
            final PortalViewCamera.Result cameraResult = PortalViewCamera.build(
                    child, parentCamera, parentState.state(),
                    gameRenderer.gameRenderState().optionsRenderState,
                    parentView.projection());
            if (cameraResult.camera() == null) {
                continue;
            }
            final PortalViewCamera childView = cameraResult.camera();
            final PortalVisibility.Result childState = visibility.extract(
                    minecraft, camera, deltaTracker, partialTick, levelRenderer,
                    childView, level);
            if (!childState.ready()) {
                continue;
            }
            final Matrix4f screenViewProjection = new Matrix4f(parentView.projection())
                    .mul(parentView.viewRotation());
            final PortalMaskGeometry.Mask mask = PortalMaskGeometry.build(
                    child.shape(), screenViewProjection,
                    new Vector3d(parentCamera.pos.x, parentCamera.pos.y, parentCamera.pos.z),
                    width, height);
            if (mask.isEmpty()) {
                continue;
            }
            final ChunkSectionsToRender chunkRender = chunkSections.prepare(
                    levelRenderer.sectionRenderDispatcher(), childView.viewRotation(),
                    childState.sections(), atlasWidth, atlasHeight, options);
            return new PortalRenderData(child, childView, childState.state(), childState.hitboxes(),
                    childState.sections(), screenViewProjection, parentCamera.pos,
                    mask, chunkRender, 2, 1, childState.sectionCount());
        }
        return null;
    }

    private static boolean isVisible(CameraRenderState camera, PortalSnapshot portal) {
        if (camera == null || camera.pos == null || portal.plane() == null) {
            return false;
        }
        if (camera.pos.distanceToSqr(
                portal.plane().origin().x, portal.plane().origin().y,
                portal.plane().origin().z)
                > PortalCaptureSettings.MAX_CAPTURE_DISTANCE_SQUARED) {
            return false;
        }
        if (camera.cullFrustum == null || !camera.initialized) {
            return true;
        }
        final var bounds = portal.shape().bounds();
        return camera.cullFrustum.isVisible(new AABB(
                bounds.min().x, bounds.min().y, bounds.min().z,
                bounds.max().x, bounds.max().y, bounds.max().z));
    }

    private void close() {
        layers = List.of();
        lastReady.clear();
        pass.close();
        if (chunkSections != null) {
            chunkSections.close();
            chunkSections = null;
        }
    }
}
