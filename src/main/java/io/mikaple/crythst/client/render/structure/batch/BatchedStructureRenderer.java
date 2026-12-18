package io.mikaple.crythst.client.render.structure.batch;

import com.mojang.blaze3d.vertex.PoseStack;
import io.mikaple.crythst.Crythst;
import io.mikaple.crythst.client.network.ClientStructureCache;
import io.mikaple.crythst.client.network.ClientStructureSnapshot;
import io.mikaple.crythst.client.render.block.SpecialBlockLight;
import io.mikaple.crythst.client.render.block.SpecialBlockRenderContext;
import io.mikaple.crythst.client.render.block.SpecialBlockRenderer;
import io.mikaple.crythst.client.render.block.SpecialBlockRenderers;
import io.mikaple.crythst.client.render.RenderFrameClock;
import io.mikaple.crythst.client.render.light.StructureLightOccluder;
import io.mikaple.crythst.client.render.structure.RealStructureBlockRenderer;
import io.mikaple.crythst.integration.fabric.CrythstFabric;
import io.mikaple.crythst.integration.fabric.client.ClientPhysicsView;
import io.mikaple.crythst.integration.fabric.client.StructureBlockRenderer;
import io.mikaple.crythst.integration.minecraft.structure.StructureBlockSnapshots;
import io.mikaple.crythst.math.Aabb;
import io.mikaple.crythst.math.Transform3d;
import io.mikaple.crythst.physics.structure.PhysicsStructure;
import io.mikaple.crythst.physics.structure.StructureRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.BlockModelRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Batched replacement for the per-block structure renderer.
 *
 * <h2>Why</h2>
 * {@link RealStructureBlockRenderer} resolves a {@code BlockStateModel} per block
 * and calls {@code SubmitNodeCollector.submitBlockModel} once per block. A
 * 32,768-block structure therefore produces up to 32,768 submit nodes, and
 * every frame the feature renderer walks all of their model parts and quads.
 * In 26.4.1 that is the dominant cost for large moving structures.
 *
 * <h2>Approach</h2>
 * This renderer mirrors the "Option C" idea used by sable's
 * {@code SubLevelBatchedTerrainRenderer}: group geometry at section granularity
 * and submit as few batches as possible. Since Crythst structures are not
 * vanilla chunks, it cannot reuse the terrain pipeline directly, so it caches a
 * compact section-local vertex soup and replays it through
 * {@link SubmitNodeCollector#submitCustomGeometry}:
 *
 * <ul>
 *   <li>One {@link StructureBatchCache.Body} per physics body, split into
 *       16x16x16 local sections.</li>
 *   <li>Per section and render layer ({@link BlockGeometry.Layer}), one
 *       {@link SectionMesh} containing positions, atlas UVs, normals, tint
 *       colours and light emission.</li>
 *   <li>One submit node per non-empty section/layer per frame instead of one
 *       per block. A typical structure drops from tens of thousands of nodes
 *       to dozens.</li>
 *   <li>The interpolated structure transform is applied through a PoseStack
 *       built from a camera-relative section origin, so only small floats reach
 *       the vertex data.</li>
 * </ul>
 *
 * <h2>Correctness</h2>
 * Geometry is split per <em>quad's</em> {@code ChunkSectionLayer}, not per block,
 * so opaque, cutout and translucent faces of the same block go to the right
 * moving-block render type. UVs come from {@code BakedQuad.packedUV} via
 * vanilla's {@code UVPair}; normals come from the baked quad direction (with a
 * winding fallback); light emission is preserved. Tinted states use the client
 * block tint source when it can resolve without a world, and white otherwise.
 *
 * <h2>Registration</h2>
 * <pre>{@code
 * BatchedStructureRenderer.register();
 * }</pre>
 * Put that line in {@code CrythstClient.onInitializeClient()} (the file is
 * owned by another task and is intentionally not edited here). It registers
 * this renderer, the snapshot producer, a resource-reload listener, and
 * disables the per-block renderer so structures are not drawn twice.
 */
public final class BatchedStructureRenderer {
    /** Maximum section/layer submit nodes per frame. */
    private static final int MAX_BATCHES_PER_FRAME = 8_192;
    /** Maximum vertices built into caches per frame, to smooth first-use hitches. */
    private static final long MAX_BUILD_VERTICES_PER_FRAME = 250_000L;
    /** Maximum individual blocks submitted through the legacy fallback path per frame. */
    private static final int MAX_FALLBACK_BLOCKS_PER_FRAME = 4_096;
    /** Maximum debug cuboids emitted for snapshot-less structures per frame. */
    private static final int MAX_FALLBACK_BOXES = 4_096;
    /** Maximum snapshot-less structures considered per frame. */
    private static final int MAX_FALLBACK_BODIES = 64;
    /** Maximum special block renderer calls per frame. */
    private static final int MAX_SPECIAL_BLOCKS_PER_FRAME = 1_024;
    /**
     * Maximum per-face world lightmap lookups per frame. Faces keep their
     * previous sample and only re-sample when the structure moves them into a
     * new world cell or on the slow refresh, so steady-state cost is far below
     * this cap.
     */
    private static final int MAX_FACE_LIGHT_SAMPLES_PER_FRAME = 16_384;
    /** Default distance cut-off in blocks. */
    private static final double DEFAULT_RENDER_DISTANCE = 512.0;

    private static final AtomicBoolean REGISTERED = new AtomicBoolean();
    private static final NetworkStructureSource NETWORK = new NetworkStructureSource();
    private static final StructurePoseMonitor POSE_MONITOR = new StructurePoseMonitor();
    /** Main view state; portal destination views borrow a separate state. */
    private static final ViewState MAIN_VIEW = new ViewState();
    private static final ViewState PORTAL_VIEW = new ViewState();
    private static boolean portalViewActive;
    private static final Comparator<StructureBatchCache.SectionView> NEAR_FIRST =
            Comparator.comparingDouble(view -> view.distanceSq);
    private static final Comparator<StructureBatchCache.SectionView> FAR_FIRST =
            NEAR_FIRST.reversed();

    private static volatile boolean enabled = true;
    private static volatile double renderDistance = DEFAULT_RENDER_DISTANCE;
    private static volatile BatchStats stats = BatchStats.EMPTY;

    private BatchedStructureRenderer() {
    }

    /**
     * Per-view scratch buffers, counters and frame state. The main view and a
     * portal destination view never share these, so one view's collection,
     * sorting, culling counts or lighting cannot corrupt the other.
     */
    private static final class ViewState {
        final List<StructureBatchCache.SectionView> opaque = new ArrayList<>();
        final List<StructureBatchCache.SectionView> translucent = new ArrayList<>();
        final List<StructureBatchCache.SectionView> fallbackSections = new ArrayList<>();
        final List<StructureBatchCache.SectionView> specialSections = new ArrayList<>();
        final List<StructureRenderState> fallbackBodyStates = new ArrayList<>();
        final List<CutStructureRenderer.View> cutViews = new ArrayList<>();
        final Set<Long> serverBodyIds = new HashSet<>();
        final IdentityHashMap<StructureBatchCache.Body, StructureBatchCache.Frame> frames =
                new IdentityHashMap<>();
        final List<StructureBatchCache.SectionView> sectionPool = new ArrayList<>();
        final IdentityHashMap<SectionMesh, SectionMesh.LightedRenderer> renderers =
                new IdentityHashMap<>();
        final PoseStack framePose = new PoseStack();
        final Vector3d scratch = new Vector3d();
        final int[] lightBudget = new int[1];
        int sectionPoolUsed;
        long frameNanos;
        long buildBudget;
        int submittedBatches;
        long submittedVertices;
        int culledSections;
        int culledByDistance;
        int culledByFrustum;
        int culledByOcclusion;
        boolean occlusionCullingActive;
        int fallbackBlocks;
        int fallbackBodies;
        int specialBlocks;

        void reset(long frameNanos) {
            this.frameNanos = frameNanos;
            opaque.clear();
            translucent.clear();
            fallbackSections.clear();
            specialSections.clear();
            fallbackBodyStates.clear();
            cutViews.clear();
            serverBodyIds.clear();
            frames.clear();
            renderers.clear();
            sectionPoolUsed = 0;
            buildBudget = MAX_BUILD_VERTICES_PER_FRAME;
            lightBudget[0] = MAX_FACE_LIGHT_SAMPLES_PER_FRAME;
            submittedBatches = 0;
            submittedVertices = 0L;
            culledSections = 0;
            culledByDistance = 0;
            culledByFrustum = 0;
            culledByOcclusion = 0;
            occlusionCullingActive = false;
            fallbackBlocks = 0;
            fallbackBodies = 0;
            specialBlocks = 0;
        }

        StructureBatchCache.Frame frame(StructureBatchCache.Body body) {
            StructureBatchCache.Frame frame = frames.get(body);
            if (frame == null) {
                frame = new StructureBatchCache.Frame(body);
                frames.put(body, frame);
            }
            return frame;
        }

        StructureBatchCache.SectionView sectionView(StructureBatchCache.Section section,
                                                   StructureBatchCache.Frame frame) {
            final StructureBatchCache.SectionView view;
            if (sectionPoolUsed < sectionPool.size()) {
                view = sectionPool.get(sectionPoolUsed);
            } else {
                view = new StructureBatchCache.SectionView();
                sectionPool.add(view);
            }
            sectionPoolUsed++;
            view.begin(section, frame);
            return view;
        }

        SectionMesh.LightedRenderer renderer(SectionMesh mesh) {
            SectionMesh.LightedRenderer renderer = renderers.get(mesh);
            if (renderer == null) {
                renderer = mesh.newRenderer();
                renderers.put(mesh, renderer);
            }
            return renderer;
        }
    }

    private static ViewState acquirePortalView() {
        if (portalViewActive) {
            // Reentrant portal pass: allocate an independent state rather than
            // clobbering the outer portal view.
            return new ViewState();
        }
        portalViewActive = true;
        return PORTAL_VIEW;
    }

    private static void releasePortalView(ViewState view) {
        if (view == PORTAL_VIEW) {
            portalViewActive = false;
        }
    }

    /**
     * Registers the batched renderer. Idempotent.
     *
     * <p>Also registers the server-thread snapshot producer and a client
     * resource-reload listener, and disables both the legacy coloured renderer
     * and the per-block real renderer. F9 still toggles the legacy view; while
     * it is on, this renderer suspends itself so the two never overlap.</p>
     */
    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        StructureBlockSnapshots.register();
        LevelRenderEvents.BEFORE_GIZMOS.register(BatchedStructureRenderer::render);
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                Identifier.fromNamespaceAndPath(Crythst.MOD_ID, "batched_structure_geometry"),
                new ResourceManagerReloadListener() {
                    @Override
                    public void onResourceManagerReload(ResourceManager resourceManager) {
                        // Body meshes reference palette UVs, so both layers must
                        // go. Clearing bodies first guarantees no mesh outlives
                        // the palette generation it was built from.
                        StructureBatchCache.clearAll();
                        NETWORK.clear();
                        BlockGeometryCache.clear();
                    }
                });
        RealStructureBlockRenderer.setEnabled(false);
        StructureBlockRenderer.setBlockRenderingEnabled(false);
        Crythst.LOGGER.info("Crythst batched structure renderer registered");
    }

    /** Runtime toggle. Disabling clears the resident vertex cache. */
    public static boolean toggle() {
        final boolean next = !enabled;
        setEnabled(next);
        return next;
    }

    public static boolean enabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
        if (!value) {
            StructureBatchCache.clearAll();
            NETWORK.clear();
        }
    }

    /** Distance cut-off in blocks. Values below 16 are clamped. */
    public static void setRenderDistance(double blocks) {
        renderDistance = Math.max(16.0, blocks);
    }

    public static double renderDistance() {
        return renderDistance;
    }

    /** Resident vertex budget. Lower it on memory-constrained launchers. */
    public static void setVertexBudget(long vertices) {
        StructureBatchCache.setVertexBudget(vertices);
    }

    public static long vertexBudget() {
        return StructureBatchCache.vertexBudget();
    }

    /**
     * Enables or disables the Sable-style per-body section occlusion BFS.
     *
     * <p>Occlusion is only applied when the camera is inside the body; from
     * outside, sections are still distance/frustum culled. This switch exists
     * for A/B testing and can also be set with
     * {@code -Dcrythst.render.occlusionCulling=false}.</p>
     */
    public static void setOcclusionCullingEnabled(boolean enabled) {
        SectionCulling.setOcclusionCullingEnabled(enabled);
    }

    public static boolean occlusionCullingEnabled() {
        return SectionCulling.occlusionCullingEnabled();
    }

    /**
     * Returns the current solid-occupancy mask for a structure body, or
     * {@link StructureLightOccluder#EMPTY} when the body is not cached.
     *
     * <p>This is the same mask the mesher uses for internal face culling and
     * vertex AO. It is read-only and independent of the camera; consumers such
     * as entity shading can query {@link StructureLightOccluder#isSolid} in
     * structure-local voxel coordinates. Minecraft's global light engine is not
     * modified.</p>
     */
    public static StructureLightOccluder lightOccluder(ResourceKey<Level> dimension, long bodyId) {
        return StructureBatchCache.occluder(dimension, bodyId);
    }

    /** Most recent frame's counters. */
    public static BatchStats stats() {
        return stats;
    }

    /** Most recent frame's counters as a single human-readable line. */
    public static String statsText() {
        return stats.summary();
    }

    /**
     * Rate-limited render pose-delta diagnostics. Intended to be appended to
     * {@code /crythst timing} by the command owner:
     * <pre>{@code
     * source.sendSuccess(() -> Component.literal(physics.timingText()
     *         + " | " + BatchedStructureRenderer.poseDiagnosticsText()), false);
     * }</pre>
     */
    public static String poseDiagnosticsText() {
        final String pose = POSE_MONITOR.summary();
        final String culling = cullingDiagnosticsText();
        if (pose.isEmpty()) {
            return culling;
        }
        return culling.isEmpty() ? pose : pose + " | " + culling;
    }

    /**
     * Last frame's section-culling counters, suitable for {@code /crythst
     * timing}. Shows how many sections were rejected by distance, frustum and
     * occlusion, plus how many enclosed full solid blocks contributed no
     * quads.
     */
    public static String cullingDiagnosticsText() {
        return stats.cullingSummary();
    }

    /**
     * Collects this frame's structure geometry. Invoked from
     * {@code LevelRenderEvents.BEFORE_GIZMOS}.
     */
    public static void render(LevelSubmitContext context) {
        final LevelRenderState levelState = context.levelState();
        submit(Minecraft.getInstance(), levelState == null ? null : levelState.cameraRenderState,
                context.submitNodeCollector(), true);
    }

    /** Collects another view into its own submit list during the same frame. */
    public static void submitPortalView(Minecraft client, CameraRenderState camera,
                                        SubmitNodeCollector collector) {
        submit(client, camera, collector, false);
    }

    private static void submit(Minecraft client, CameraRenderState camera,
                               SubmitNodeCollector collector, boolean mainView) {
        if (!enabled || client.level == null || !CrythstFabric.config().enabled
                || StructureBlockRenderer.blockRenderingEnabled()
                || camera == null || camera.pos == null || collector == null) {
            return;
        }

        final ResourceKey<Level> dimension = client.level.dimension();
        // One timestamp per render frame, shared by the main view, portal
        // destination views and portal plane sampling.
        final long frameNanos = RenderFrameClock.frameNanos();
        final ViewState view;
        if (mainView) {
            view = MAIN_VIEW;
            view.reset(frameNanos);
            // Structure poses are published on the server tick boundary and
            // network poses arrive at ~20 Hz. Sampling them with the client
            // partial tick makes the mesh jump whenever a server update lands
            // mid-client-tick, so both the local and network paths use the same
            // timestamped, one-tick-delayed frame time instead.
            POSE_MONITOR.beginFrame(frameNanos);
            StructureBatchCache.beginFrame(dimension);
            NETWORK.beginFrame();
        } else {
            view = acquirePortalView();
            view.reset(frameNanos);
        }
        try {
            submitView(client, dimension, camera, collector, mainView, view, frameNanos);
        } finally {
            if (!mainView) {
                releasePortalView(view);
            }
        }
    }

    private static void submitView(Minecraft client, ResourceKey<Level> dimension,
                                   CameraRenderState camera, SubmitNodeCollector collector,
                                   boolean mainView, ViewState view, long frameNanos) {
        final long frameStart = System.nanoTime();
        final float alpha = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        final List<PhysicsStructure> structures = ClientPhysicsView.structures();
        final Set<Long> serverBodyIds = view.serverBodyIds;
        final double maxDistanceSq = renderDistance * renderDistance;
        final long buildStart = System.nanoTime();

        // Singleplayer/unintegrated path: live physics render states plus the
        // server-thread block snapshots. These body ids win over network data.
        for (PhysicsStructure structure : structures) {
            final StructureRenderState state = structure.renderStateAt(frameNanos);
            serverBodyIds.add(state.bodyId());
            if (mainView) {
                POSE_MONITOR.observe(state.bodyId(), state.pose());
            }

            final StructureBlockSnapshots.Snapshot snapshot =
                    StructureBlockSnapshots.get(dimension, state.bodyId());
            if (structure.cut() != null) {
                if (snapshot != null && snapshot.nonAirBlocks() > 0) {
                    view.cutViews.add(new CutStructureRenderer.View(
                            StructureBatchSnapshots.fromServer(snapshot), state.pose(),
                            state.blockScale(), camera));
                } else {
                    final ClientStructureSnapshot network = ClientStructureCache.get(state.bodyId());
                    if (network != null && network.nonAirBlocks() > 0) {
                        view.cutViews.add(new CutStructureRenderer.View(
                                StructureBatchSnapshots.fromClient(network), state.pose(),
                                network.blockScale(), camera));
                    }
                }
                continue;
            }
            if (snapshot == null || snapshot.nonAirBlocks() <= 0) {
                // The singleplayer block-snapshot producer caps large or
                // unsupported volumes. If network sync already delivered the
                // same body, use that geometry instead of dropping to cuboids.
                final ClientStructureSnapshot network = ClientStructureCache.get(state.bodyId());
                if (network != null && network.nonAirBlocks() > 0) {
                    final StructureBatchSnapshots.Snapshot geometry = NETWORK.geometry(network);
                    final double blockScale = network.blockScale();
                    // Cull against the rendered snapshot bounds, not the
                    // collider AABB: non-collidable blocks at a structure edge
                    // may make the mesh larger than the physics shape.
                    if (!isVisible(camera, StructureBatchSnapshots.worldBounds(
                            geometry, state.pose(), blockScale),
                            bodyFrustumMargin(blockScale))) {
                        continue;
                    }
                    final StructureBatchCache.Body body = StructureBatchCache.getOrCreate(
                            dimension, geometry, blockScale);
                    final StructureBatchCache.Frame frame = view.frame(body);
                    frame.begin(state.pose(), blockScale, camera);

                    if (view.buildBudget > 0L) {
                        view.buildBudget -= StructureBatchCache.buildPending(body, view.buildBudget);
                    }
                    collectSections(view, body, frame, camera, maxDistanceSq);
                    continue;
                }
                if (isVisible(camera, state.aabb(),
                        bodyFrustumMargin(state.blockScale()))
                        && view.fallbackBodyStates.size() < MAX_FALLBACK_BODIES) {
                    view.fallbackBodyStates.add(state);
                }
                continue;
            }

            final StructureBatchSnapshots.Snapshot geometry =
                    StructureBatchSnapshots.fromServer(snapshot);
            final double blockScale = state.blockScale();
            // Snapshot bounds cover every rendered block, including
            // non-collidable edge blocks that the collider AABB can miss.
            if (!isVisible(camera, StructureBatchSnapshots.worldBounds(
                    geometry, state.pose(), blockScale),
                    bodyFrustumMargin(blockScale))) {
                continue;
            }

            final StructureBatchCache.Body body = StructureBatchCache.getOrCreate(
                    dimension, geometry, blockScale);
            final StructureBatchCache.Frame frame = view.frame(body);
            frame.begin(state.pose(), blockScale, camera);

            if (view.buildBudget > 0L) {
                view.buildBudget -= StructureBatchCache.buildPending(body, view.buildBudget);
            }
            collectSections(view, body, frame, camera, maxDistanceSq);
        }

        // Multiplayer path: snapshots received from the server. Structures that
        // already came from ClientPhysicsView are skipped so a body is never
        // drawn twice in singleplayer.
        for (ClientStructureSnapshot network : ClientStructureCache.snapshots()) {
            if (network.nonAirBlocks() <= 0 || serverBodyIds.contains(network.bodyId())) {
                continue;
            }

            final StructureBatchSnapshots.Snapshot geometry = NETWORK.geometry(network);
            final Transform3d pose = ClientStructureCache.interpolatedPose(
                    network.bodyId(), frameNanos);
            if (network.cut() != null) {
                view.cutViews.add(new CutStructureRenderer.View(geometry, pose,
                        network.blockScale(), camera));
                continue;
            }
            if (mainView) {
                POSE_MONITOR.observe(network.bodyId(), pose);
            }
            final double blockScale = network.blockScale();
            if (!isVisible(camera, StructureBatchSnapshots.worldBounds(
                    geometry, pose, blockScale), bodyFrustumMargin(blockScale))) {
                continue;
            }

            final StructureBatchCache.Body body = StructureBatchCache.getOrCreate(
                    dimension, geometry, blockScale);
            final StructureBatchCache.Frame frame = view.frame(body);
            frame.begin(pose, blockScale, camera);

            if (view.buildBudget > 0L) {
                view.buildBudget -= StructureBatchCache.buildPending(body, view.buildBudget);
            }
            collectSections(view, body, frame, camera, maxDistanceSq);
        }

        final long buildEnd = System.nanoTime();
        if (mainView) {
            StructureBatchCache.retryOverBudgetSections();
        }

        // Opaque/cutout: near-to-far improves early depth rejection. The
        // translucent pass writes depth, so it must be sorted far-to-near or a
        // near section can hide every translucent section behind it.
        view.opaque.sort(NEAR_FIRST);
        for (StructureBatchCache.SectionView section : view.opaque) {
            if (view.submittedBatches >= MAX_BATCHES_PER_FRAME) {
                break;
            }
            submitOpaque(view, section, collector, client.level, view.lightBudget);
        }

        view.translucent.sort(FAR_FIRST);
        for (StructureBatchCache.SectionView section : view.translucent) {
            if (view.submittedBatches >= MAX_BATCHES_PER_FRAME) {
                break;
            }
            submitTranslucent(view, section, collector, client.level, view.lightBudget);
        }

        if (!view.fallbackSections.isEmpty()) {
            view.fallbackSections.sort(NEAR_FIRST);
            int remaining = MAX_FALLBACK_BLOCKS_PER_FRAME;
            for (StructureBatchCache.SectionView section : view.fallbackSections) {
                if (remaining <= 0) {
                    break;
                }
                final int submitted = submitFallbackSection(
                        view, section, collector, remaining);
                remaining -= submitted;
                view.fallbackBlocks += submitted;
            }
        }

        if (!view.specialSections.isEmpty()) {
            view.specialSections.sort(NEAR_FIRST);
            view.specialBlocks += submitSpecialSections(
                    view, client.level, camera, collector, alpha);
        }

        if (!view.fallbackBodyStates.isEmpty()) {
            int remaining = MAX_FALLBACK_BOXES;
            for (StructureRenderState state : view.fallbackBodyStates) {
                if (remaining <= 0) {
                    break;
                }
                final int emitted = FallbackCuboids.submit(state, camera, collector, remaining);
                remaining -= emitted;
                if (emitted > 0) {
                    view.fallbackBodies++;
                }
            }
        }

        if (!view.cutViews.isEmpty()) {
            CutStructureRenderer.submitAll(view.cutViews, collector, client);
        }

        if (!mainView) {
            return;
        }
        POSE_MONITOR.endFrame(frameNanos);

        final long frameEnd = System.nanoTime();
        final double buildMillis = (buildEnd - buildStart) / 1_000_000.0;
        final double submitMillis = (frameEnd - frameStart) / 1_000_000.0 - buildMillis;

        stats = new BatchStats(
                StructureBatchCache.frame(),
                StructureBatchCache.bodyCount(),
                StructureBatchCache.sectionCount(),
                StructureBatchCache.batchCount(),
                StructureBatchCache.vertexCount(),
                view.submittedBatches,
                view.submittedVertices,
                view.culledSections,
                view.culledByDistance,
                view.culledByFrustum,
                view.culledByOcclusion,
                StructureBatchCache.enclosedBlockCount(),
                view.occlusionCullingActive,
                StructureBatchCache.pendingCount(),
                StructureBatchCache.overBudgetCount(),
                view.fallbackBodies,
                view.fallbackBlocks,
                StructureBatchCache.specialCellCount(),
                view.specialBlocks,
                BlockGeometryCache.size(),
                buildMillis,
                Math.max(0.0, submitMillis));
    }

    private static void collectSections(ViewState view, StructureBatchCache.Body body,
                                        StructureBatchCache.Frame frame,
                                        CameraRenderState camera, double maxDistanceSq) {
        for (int index = 0; index < body.sections.length; index++) {
            final StructureBatchCache.Section section = body.sections[index];
            final boolean hasNormal = section.vertexCount > 0L;
            final boolean hasSpecial = section.specialCellCount > 0;
            final boolean pending = section.dirty || section.overBudget;
            if (!hasNormal && !hasSpecial && !pending) {
                continue;
            }
            final StructureBatchCache.SectionView entry = view.sectionView(section, frame);
            switch (entry.prepare(camera, maxDistanceSq)) {
                case DISTANCE -> {
                    view.culledSections++;
                    view.culledByDistance++;
                    continue;
                }
                case FRUSTUM -> {
                    view.culledSections++;
                    view.culledByFrustum++;
                    continue;
                }
                case VISIBLE, OCCLUSION -> {
                    // fall through to the optional occlusion pass
                }
            }

            // Only a section with a completed mesh may be rejected by the
            // section BFS. Dirty and over-budget sections still go through the
            // bounded per-block fallback, so they can never be hidden merely
            // because their vertex mesh is not ready yet. The BFS itself is
            // computed lazily and falls back to all-visible when the camera is
            // outside the body.
            if (section.built && !pending && SectionCulling.occlusionCullingEnabled()) {
                view.occlusionCullingActive |= frame.occlusionCullingActive();
                if (!frame.isSectionOcclusionVisible(index)) {
                    view.culledSections++;
                    view.culledByOcclusion++;
                    continue;
                }
            }

            if (hasSpecial) {
                view.specialSections.add(entry);
            }
            if (hasNormal) {
                if (section.hasOpaque()) {
                    view.opaque.add(entry);
                }
                if (section.hasTranslucent()) {
                    view.translucent.add(entry);
                }
            } else if (pending) {
                view.fallbackSections.add(entry);
            }
        }
    }

    private static void submitOpaque(ViewState view,
                                     StructureBatchCache.SectionView entry,
                                     SubmitNodeCollector collector, ClientLevel level,
                                     int[] lightBudget) {
        final StructureBatchCache.Section section = entry.section;
        final StructureBatchCache.Frame frame = entry.frame;
        entry.applyPose(view.framePose);
        final int light = lightAt(entry.centerX, entry.centerY, entry.centerZ);
        for (BlockGeometry.Layer layer : BlockGeometry.LAYERS) {
            if (layer == BlockGeometry.Layer.TRANSLUCENT) {
                continue;
            }
            final SectionMesh mesh = section.meshes[layer.index()];
            if (mesh == null) {
                continue;
            }
            if (view.submittedBatches >= MAX_BATCHES_PER_FRAME) {
                return;
            }
            final SectionMesh.LightedRenderer renderer = view.renderer(mesh);
            renderer.setFallbackLight(light);
            mesh.updateFaceLights(level, frame.pose, section.body.blockScale,
                    StructureBatchCache.frame(), lightBudget);
            collector.submitCustomGeometry(view.framePose, layer.renderType(), renderer);
            view.submittedBatches++;
            view.submittedVertices += mesh.vertexCount();
        }
    }

    private static void submitTranslucent(ViewState view,
                                          StructureBatchCache.SectionView entry,
                                          SubmitNodeCollector collector, ClientLevel level,
                                          int[] lightBudget) {
        final StructureBatchCache.Section section = entry.section;
        final StructureBatchCache.Frame frame = entry.frame;
        final SectionMesh mesh = section.meshes[BlockGeometry.Layer.TRANSLUCENT.index()];
        if (mesh == null) {
            return;
        }
        entry.applyPose(view.framePose);
        final int light = lightAt(entry.centerX, entry.centerY, entry.centerZ);
        final SectionMesh.LightedRenderer renderer = view.renderer(mesh);
        renderer.setFallbackLight(light);
        mesh.updateFaceLights(level, frame.pose, section.body.blockScale,
                StructureBatchCache.frame(), lightBudget);
        collector.submitCustomGeometry(view.framePose,
                BlockGeometry.Layer.TRANSLUCENT.renderType(), renderer);
        view.submittedBatches++;
        view.submittedVertices += mesh.vertexCount();
    }

    /**
     * Submits special-rendered blocks after the normal section batches.
     *
     * <p>The pose origin is the block's rotated minimum corner:
     * {@code T(worldCenter - camera) * R * S * T(-0.5,-0.5,-0.5)}. A renderer
     * that follows the {@link SpecialBlockRenderer} contract translates by
     * {@code +0.5} inside that pose, which cancels the trailing shift and places
     * its unit cube at the rotated block centre. The exact centre is also
     * passed through the additive {@link SpecialBlockRenderer} overload for
     * renderers that need it directly.</p>
     */
    private static int submitSpecialSections(ViewState view, ClientLevel level,
                                             CameraRenderState camera,
                                             SubmitNodeCollector collector, float partialTick) {
        int submitted = 0;
        int remaining = MAX_SPECIAL_BLOCKS_PER_FRAME;

        outer:
        for (StructureBatchCache.SectionView entry : view.specialSections) {
            final StructureBatchCache.Section section = entry.section;
            final StructureBatchCache.Frame frame = entry.frame;
            final StructureBatchCache.Body body = section.body;
            final double scale = body.blockScale;
            for (int cellIndex = 0; cellIndex < section.specialCellCount; cellIndex++) {
                if (remaining <= 0) {
                    break outer;
                }
                final SpecialBlockCell cell = section.specialCells[cellIndex];
                final SpecialBlockRenderer renderer =
                        SpecialBlockRenderers.get(cell.state().getBlock());
                if (renderer == null) {
                    continue;
                }

                final double localX = (section.originX + cell.x() + 0.5) * scale;
                final double localY = (section.originY + cell.y() + 0.5) * scale;
                final double localZ = (section.originZ + cell.z() + 0.5) * scale;
                frame.pose.transformPoint(
                        view.scratch.set(localX, localY, localZ), view.scratch);

                final Vec3 worldCenter = new Vec3(view.scratch.x, view.scratch.y, view.scratch.z);
                final BlockPos representativePos =
                        BlockPos.containing(view.scratch.x, view.scratch.y, view.scratch.z);
                final double distanceSqr = worldCenter.distanceToSqr(camera.pos);
                final SpecialBlockRenderContext blockContext = new SpecialBlockRenderContext(
                        representativePos, cell.state(), level, partialTick, camera.pos, distanceSqr);

                final int light = specialLight(level, representativePos, cell.state(),
                        view.scratch.x, view.scratch.y, view.scratch.z);

                view.framePose.setIdentity();
                view.framePose.translate(
                        (float) (view.scratch.x - frame.cameraX),
                        (float) (view.scratch.y - frame.cameraY),
                        (float) (view.scratch.z - frame.cameraZ));
                view.framePose.rotate(frame.quaternion);
                view.framePose.scale(frame.scale, frame.scale, frame.scale);
                view.framePose.translate(-0.5f, -0.5f, -0.5f);

                remaining--;
                try {
                    renderer.submit(blockContext, worldCenter, view.framePose, collector,
                            light, OverlayTexture.NO_OVERLAY);
                    submitted++;
                } catch (RuntimeException exception) {
                    Crythst.LOGGER.debug(
                            "Special block renderer failed for " + cell.state(), exception);
                }
            }
        }
        return submitted;
    }

    /**
     * Bounded per-block fallback for a section whose vertex cache is still
     * pending or cannot fit in the global budget.
     */
    private static int submitFallbackSection(ViewState view,
                                             StructureBatchCache.SectionView entry,
                                             SubmitNodeCollector collector, int budget) {
        final StructureBatchCache.Section section = entry.section;
        final StructureBatchCache.Frame frame = entry.frame;
        final Transform3d pose = frame.pose;
        final double scale = section.body.blockScale;
        final int light = lightAt(entry.centerX, entry.centerY, entry.centerZ);
        final boolean anySpecial = !SpecialBlockRenderers.isEmpty();
        int submitted = 0;

        for (int index = 0; index < section.states.length && submitted < budget; index++) {
            final BlockState blockState = section.states[index];
            if (blockState == null || blockState.isAir()
                    || (anySpecial && SpecialBlockRenderers.isRegistered(blockState.getBlock()))) {
                continue;
            }
            final BlockGeometry geometry = BlockGeometryCache.get(blockState);
            if (geometry.empty) {
                continue;
            }

            final int x = index % section.sizeX;
            final int z = (index / section.sizeX) % section.sizeZ;
            final int y = index / (section.sizeX * section.sizeZ);

            final double localX = section.localMinX + x * scale;
            final double localY = section.localMinY + y * scale;
            final double localZ = section.localMinZ + z * scale;
            pose.transformPoint(view.scratch.set(localX, localY, localZ), view.scratch);

            view.framePose.setIdentity();
            view.framePose.translate(
                    (float) (view.scratch.x - frame.cameraX),
                    (float) (view.scratch.y - frame.cameraY),
                    (float) (view.scratch.z - frame.cameraZ));
            view.framePose.rotate(frame.quaternion);
            view.framePose.scale(frame.scale, frame.scale, frame.scale);
            collector.submitBlockModel(view.framePose, geometry.fallbackRenderType, geometry.parts,
                    BlockModelRenderState.EMPTY_TINTS, light,
                    OverlayTexture.NO_OVERLAY, 0);
            submitted++;
        }
        return submitted;
    }

    /**
     * Body-level frustum margin in world units. A fixed one-block margin is
     * too small when {@code blockScale} is greater than one: a model may
     * overhang the collider by a whole voxel, which is {@code blockScale}
     * world units. This was a cause of bodies popping out at oblique view
     * angles. Small structures keep the generous one-block minimum.
     */
    private static double bodyFrustumMargin(double blockScale) {
        return Math.max(1.0, blockScale * SectionCulling.MODEL_MARGIN_BLOCKS);
    }

    private static boolean isVisible(CameraRenderState camera, Aabb bounds,
                                     double margin) {
        if (camera.cullFrustum == null || !camera.initialized) {
            return true;
        }
        return camera.cullFrustum.isVisible(new AABB(
                bounds.min().x - margin, bounds.min().y - margin, bounds.min().z - margin,
                bounds.max().x + margin, bounds.max().y + margin, bounds.max().z + margin));
    }

    private static int specialLight(ClientLevel level, BlockPos pos, BlockState state,
                                    double worldX, double worldY, double worldZ) {
        try {
            return SpecialBlockLight.getLightCoords(level, pos, state);
        } catch (RuntimeException ignored) {
            return lightAt(worldX, worldY, worldZ);
        }
    }

    static int lightAt(double x, double y, double z) {
        final ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return LightCoordsUtil.FULL_BRIGHT;
        }
        final BlockPos pos = BlockPos.containing(x, y, z);
        // Sample neighbouring air as well as the centre, which may lie inside
        // terrain. Ignore unavailable columns without brightening real shadows.
        int light = sampleWorldLight(level, pos);
        for (Direction direction : Direction.values()) {
            final int neighbour = sampleWorldLight(level, pos.relative(direction));
            if (neighbour >= 0) {
                light = light < 0 ? neighbour : LightCoordsUtil.max(light, neighbour);
            }
        }
        if (light >= 0) {
            return light;
        }
        return level.dimensionType().hasSkyLight() ? LightCoordsUtil.FULL_SKY : 0;
    }

    /** Returns -1 for unavailable light data. Zero is a valid sample. */
    static int sampleWorldLight(Level level, BlockPos pos) {
        try {
            if (!level.isLoaded(pos) || !level.getLightEngine()
                    .lightOnInColumn(SectionPos.getZeroNode(SectionPos.asLong(pos)))) {
                return -1;
            }
            return LightCoordsUtil.getLightCoords(level, pos);
        } catch (RuntimeException ignored) {
            return -1;
        }
    }
}
