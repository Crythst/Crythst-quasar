package io.mikaple.crythst.physics.structure;

import io.mikaple.crythst.api.block.BlockEntityStructureActor;
import io.mikaple.crythst.api.block.StructureBlockHooks;
import io.mikaple.crythst.api.block.StructureBlockStateSnapshot;
import io.mikaple.crythst.api.physics.constraint.StructureConstraintConfiguration;
import io.mikaple.crythst.api.physics.constraint.StructureConstraintHandle;
import io.mikaple.crythst.math.Aabb;
import io.mikaple.crythst.math.InterpolatedPose;
import io.mikaple.crythst.math.OrientedBox;
import io.mikaple.crythst.math.Transform3d;
import io.mikaple.crythst.physics.body.BodyDef;
import io.mikaple.crythst.physics.body.BodyHandle;
import io.mikaple.crythst.physics.body.BodyType;
import io.mikaple.crythst.physics.constraint.ConstraintDef;
import io.mikaple.crythst.physics.constraint.ConstraintHandle;
import io.mikaple.crythst.physics.material.PhysicsMaterial;
import io.mikaple.crythst.physics.tick.PoseTimeline;
import io.mikaple.crythst.physics.voxel.VoxelColliderBuilder;
import io.mikaple.crythst.physics.voxel.VoxelColliderData;
import io.mikaple.crythst.physics.voxel.VoxelVolume;
import io.mikaple.crythst.physics.world.PhysicsWorld;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.List;

/**
 * One rigid moving block structure.
 *
 * <p>The block grid is collapsed into merged boxes, their combined centre of
 * mass becomes the body origin. Bullet derives the rigid body's rotational
 * inertia from the compound collision shape, while {@link VoxelColliderData}
 * exposes the same distribution as a full 3x3 tensor for analysis and custom
 * backends. The structure keeps a render-time {@link InterpolatedPose} so a
 * tilted or tumbling structure can be drawn smoothly between fixed steps.</p>
 */
public final class PhysicsStructure implements AutoCloseable {
    private final PhysicsWorld world;
    private final BodyHandle body;
    private final StructureDef definition;
    private final StructureCut cut;
    private VoxelVolume volume;
    private final io.mikaple.crythst.physics.voxel.VoxelColliderOptions colliderOptions;
    private final double blockScale;
    private final double massScale;
    private final InterpolatedPose renderPose = new InterpolatedPose();
    /**
     * Timestamped render timeline used by renderers. The legacy
     * {@link InterpolatedPose} above is kept for the public alpha API and for
     * diagnostics; render sampling is driven by wall time because server-tick
     * publishes and the client partial tick are not phase-locked.
     */
    private final PoseTimeline renderTimeline = new PoseTimeline();

    private volatile VoxelColliderData collider;
    private volatile Vector3d centerOfMassOffset;
    /** Only allocated when a block-change listener exists for this volume. */
    private volatile StructureBlockStateSnapshot blockStateSnapshot;
    /**
     * Cached block-entity actors discovered in the auxiliary ticking level.
     * Empty until {@code LevelPhysics} attaches the structure. Rebuilt on
     * refresh and cleared by {@link #reindex(VoxelVolume)} and {@link #close()}.
     */
    private volatile List<BlockEntityStructureActor> blockEntityActors = List.of();
    /** Last visual-content hash for stateful volumes, or {@code 0}. */
    private long volumeContentHash;
    /** Incremented whenever the voxel content is rebuilt or edited. */
    private volatile long contentRevision;
    /** Incremented when mirrored block-entity NBT changes. */
    private volatile long blockEntityRevision;
    /**
     * Incremented whenever the pose is set or teleported as a discontinuity.
     * The network sync uses it to flag pose updates that must snap on clients
     * instead of interpolating (including short portal traversal hops).
     */
    private volatile long poseDiscontinuityRevision;
    private boolean closed;

    public PhysicsStructure(PhysicsWorld world, StructureDef definition) {
        this.world = world;
        this.definition = definition;
        this.cut = definition.cut();
        this.volume = definition.volume();
        this.colliderOptions = definition.colliderOptions();
        this.blockScale = definition.colliderOptions().blockScale();
        this.massScale = definition.massScale();
        this.collider = cut == null
                ? VoxelColliderBuilder.buildCached(definition.volume(), definition.colliderOptions(),
                        StructureBlockHooks.colliderHooks(definition.volume()))
                : VoxelColliderBuilder.buildClipped(definition.volume(), definition.colliderOptions(),
                        StructureBlockHooks.colliderHooks(definition.volume()), cut);
        this.volumeContentHash = definition.volume().contentHashIncludesVisualState()
                ? definition.volume().contentHash() : 0L;
        if (collider.mass() <= 0.0 || collider.isEmpty()) {
            throw new IllegalArgumentException("Structure volume contains no solid blocks with collision geometry");
        }
        this.blockStateSnapshot = StructureBlockHooks.captureBlockStates(definition.volume());
        this.centerOfMassOffset = collider.centerOfMass().mul(blockScale);

        final Transform3d bodyTransform = bodyTransformFor(definition.pose());
        final BodyDef.Builder builder = BodyDef.builder(collider.toCompoundShape(), definition.type())
                .transform(bodyTransform)
                .material(definition.material())
                .filter(definition.filter())
                .damping(definition.linearDamping(), definition.angularDamping())
                .ccd(definition.ccd())
                .userData(definition.userData());

        if (definition.type() == BodyType.DYNAMIC) {
            builder.mass(collider.mass() * massScale);
        }

        this.body = world.createBody(builder.build());
        this.body.setUserData(this);
        final Transform3d initialPose = pose();
        this.renderPose.reset(initialPose);
        this.renderTimeline.reset(initialPose, System.nanoTime());
    }

    private Transform3d bodyTransformFor(Transform3d structurePose) {
        return Transform3d.of(structurePose.transformPoint(centerOfMassOffset), structurePose.rotation());
    }

    public PhysicsWorld world() {
        return world;
    }

    public BodyHandle body() {
        return body;
    }

    public VoxelColliderData collider() {
        return collider;
    }

    public StructureDef definition() {
        return definition;
    }

    /** Clip plane applied to this structure, or {@code null}. */
    public StructureCut cut() {
        return cut;
    }

    public VoxelVolume volume() {
        return volume;
    }

    /**
     * Immutable snapshot of the block-entity physics actors currently attached
     * to this structure.
     *
     * <p>The list is discovered by {@code LevelPhysics} from the auxiliary
     * ticking level and cached here. Reading it is cheap and safe from the
     * server thread; the returned list is immutable. Client/render code should
     * not invoke actors.</p>
     *
     * @return actors in discovery order, or an empty list
     */
    public List<BlockEntityStructureActor> blockEntityActors() {
        return blockEntityActors;
    }

    /**
     * Replaces the cached actor list.
     *
     * <p>Internal plumbing used by {@code LevelPhysics} after copying blocks
     * into the auxiliary level. Mods should not call this directly; the next
     * refresh or reindex rebuilds it.</p>
     *
     * @param actors actor snapshot, or {@code null} to clear
     */
    public void setBlockEntityActors(List<BlockEntityStructureActor> actors) {
        blockEntityActors = actors == null || actors.isEmpty() ? List.of() : List.copyOf(actors);
    }

    /**
     * Clears the cached actor list without rebuilding it.
     *
     * <p>Called by {@link #reindex(VoxelVolume)} and {@link #close()} so a
     * stale actor from the previous block set is never invoked. A subsequent
     * {@code LevelPhysics#refreshStructure} rediscovers the actors.</p>
     */
    public void invalidateBlockEntityActors() {
        blockEntityActors = List.of();
    }

    public double blockScale() {
        return blockScale;
    }

    public double massScale() {
        return massScale;
    }

    /**
     * Current structure pose (not the internal centre-of-mass body pose).
     */
    public Transform3d pose() {
        final Transform3d bodyPose = body.transform();
        final Vector3d structurePosition = new Vector3d(bodyPose.position())
                .sub(new Vector3d(centerOfMassOffset).rotate(bodyPose.rotation()));
        return Transform3d.of(structurePosition, bodyPose.rotation());
    }

    /**
     * Samples the legacy alpha-based render pose between the last two
     * published server ticks.
     *
     * <p>This method is retained for API compatibility and for deterministic
     * tests. Renderers should use {@link #interpolatedPoseAt(long)} or
     * {@link #renderState(double)}: the server tick boundary is not
     * phase-locked to the client partial tick, so sampling a server-tick pose
     * pair with the client alpha can jump whenever a server tick lands inside
     * a client tick.</p>
     *
     * <p>{@code alpha} is expected to be Minecraft's tick partial tick
     * ({@code DeltaTracker#getGameTimeDeltaPartialTick}). The physics clock's
     * own accumulator is intentionally <em>not</em> used here: a server tick
     * may run several fixed substeps in a burst, so its remainder does not
     * describe how far the render clock has advanced between ticks.</p>
     */
    public Transform3d interpolatedPose(double alpha) {
        return renderPose.sample(alpha);
    }

    /**
     * Samples the timestamped render timeline at {@code nowNanos}. The newest
     * pose is delayed by one smoothed publish interval, so motion is smooth at
     * frame rate regardless of server/client tick phase.
     */
    public Transform3d interpolatedPoseAt(long nowNanos) {
        return renderTimeline.sample(nowNanos);
    }

    public void setPose(Transform3d structurePose) {
        body.setTransform(bodyTransformFor(structurePose));
        body.activate();
        // A direct pose set is a discontinuity, not a tick-to-tick movement.
        renderPose.reset(structurePose);
        renderTimeline.reset(structurePose, System.nanoTime());
        poseDiscontinuityRevision++;
    }

    public void teleport(Transform3d structurePose) {
        body.teleport(bodyTransformFor(structurePose));
        renderPose.reset(structurePose);
        renderTimeline.reset(structurePose, System.nanoTime());
        poseDiscontinuityRevision++;
    }

    /** Revision counter of explicit pose sets and teleports. Diagnostics/sync only. */
    public long poseDiscontinuityRevision() {
        return poseDiscontinuityRevision;
    }

    /**
     * Copies the body pose into the render interpolation buffers. Call exactly
     * once per server tick, after simulation, so each timestamp marks the end
     * of that tick's substep batch. Do not call once per physics substep:
     * substeps run in a burst inside one server tick, and the renderer would
     * then see every substep as a separate tick.
     */
    public void syncRenderPose() {
        final Transform3d current = pose();
        renderPose.push(current);
        renderTimeline.push(current, System.nanoTime());
    }

    /**
     * Translation distance covered by the current render interpolation pair.
     * Diagnostic only; used by {@code /crythst timing}.
     */
    public double renderPoseTranslationDelta() {
        return renderPose.previous().position().distance(renderPose.current().position());
    }

    /**
     * Rotation angle in radians covered by the current render interpolation
     * pair. Diagnostic only; used by {@code /crythst timing}.
     */
    public double renderPoseAngleDelta() {
        final Quaterniond previous = renderPose.previous().rotation();
        final Quaterniond current = renderPose.current().rotation();
        final double dot = Math.abs(previous.x() * current.x()
                + previous.y() * current.y()
                + previous.z() * current.z()
                + previous.w() * current.w());
        return 2.0 * Math.acos(Math.min(1.0, dot));
    }

    /** One-tick render delay currently used by the timestamped timeline. */
    public long renderTimelineDelayNanos() {
        return renderTimeline.delayNanos();
    }

    /** Number of render-timeline teleport/split/stale-gap snaps so far. */
    public long renderTimelineSnapCount() {
        return renderTimeline.snapCount();
    }

    public OrientedBox obb() {
        return body.obb();
    }

    public Aabb aabb() {
        return body.aabb();
    }

    /**
     * Render-thread-safe snapshot. Does not touch native physics state.
     *
     * <p>The {@code alpha} argument is retained for source compatibility but is
     * no longer used to sample the pose. Physics poses are published on the
     * server tick boundary, which is not phase-locked to the client partial
     * tick; callers therefore get the timestamped frame-time sample instead.
     * Use {@link #renderStateAt(long)} when several structures must be sampled
     * at exactly the same frame time.</p>
     */
    public StructureRenderState renderState(double alpha) {
        return renderStateAt(System.nanoTime());
    }

    /**
     * Render-thread-safe snapshot sampled at an explicit monotonic frame time.
     */
    public StructureRenderState renderStateAt(long nowNanos) {
        return new StructureRenderState(body.id(), renderTimeline.sample(nowNanos),
                collider, centerOfMassOffset, blockScale);
    }

    /**
     * World-space centre of a block addressed in structure-local voxel
     * coordinates.
     */
    public Vector3d blockCenter(Vector3d dest, int x, int y, int z) {
        final Vector3d local = new Vector3d(
                (x + 0.5) * blockScale,
                (y + 0.5) * blockScale,
                (z + 0.5) * blockScale
        ).sub(centerOfMassOffset);
        return body.transform().transformPoint(local, dest);
    }

    public Vector3d blockCenter(int x, int y, int z) {
        return blockCenter(new Vector3d(), x, y, z);
    }

    /**
     * Converts a world-space point into structure-local voxel coordinates.
     */
    public Vector3d worldToVoxel(Vector3d dest, Vector3dc worldPoint) {
        final Vector3d bodyLocal = body.transform().inverseTransformPoint(worldPoint);
        return dest.set(bodyLocal)
                .add(centerOfMassOffset)
                .mul(1.0 / blockScale)
                .sub(0.5, 0.5, 0.5);
    }

    public Vector3d velocityAt(Vector3dc worldPoint) {
        final Transform3d bodyPose = body.transform();
        final Vector3d relative = new Vector3d(worldPoint).sub(bodyPose.position());
        return new Vector3d(body.angularVelocity()).cross(relative).add(body.linearVelocity());
    }

    /**
     * Rebuilds the collider after blocks changed. The current world pose is
     * preserved even when the centre of mass shifts.
     */
    public void reindex(VoxelVolume newVolume) {
        final boolean stateful = newVolume.contentHashIncludesVisualState();
        final long newVolumeHash = stateful ? newVolume.contentHash() : 0L;
        // A stateful volume reports visual blocks too, so an identical hash on
        // the same object means no net add/remove/edit happened. This is the
        // common no-op path after a mirrored auxiliary tick.
        if (stateful && newVolume == this.volume && newVolumeHash == this.volumeContentHash) {
            return;
        }
        // Actors are tied to the old block set; do not invoke them again until
        // LevelPhysics refreshes the auxiliary level and rediscovers them.
        invalidateBlockEntityActors();
        final StructureBlockStateSnapshot previousStates = this.blockStateSnapshot;
        final VoxelColliderData newCollider = cut == null
                ? VoxelColliderBuilder.buildCached(
                        newVolume, colliderOptions, StructureBlockHooks.colliderHooks(this, newVolume))
                : VoxelColliderBuilder.buildClipped(
                        newVolume, colliderOptions, StructureBlockHooks.colliderHooks(this, newVolume), cut);
        if (newCollider.mass() <= 0.0 || newCollider.isEmpty()) {
            throw new IllegalArgumentException("New volume contains no solid blocks with collision geometry");
        }

        final boolean colliderChanged = newCollider != this.collider;
        this.collider = newCollider;
        // Keep volume() in sync with the new grid. Snapshot producers and
        // auxiliary level refreshes read this field after reindexing.
        this.volume = newVolume;
        if (colliderChanged) {
            final Transform3d oldBodyPose = body.transform();
            final Vector3d structurePosition = new Vector3d(oldBodyPose.position())
                    .sub(new Vector3d(centerOfMassOffset).rotate(oldBodyPose.rotation()));
            this.centerOfMassOffset = newCollider.centerOfMass().mul(blockScale);
            final double newMass = newCollider.mass() * massScale;
            body.setShape(newCollider.toCompoundShape(),
                    body.type() == BodyType.DYNAMIC ? newMass : 0.0);

            final Vector3d newBodyPosition = new Vector3d(structurePosition)
                    .add(new Vector3d(centerOfMassOffset).rotate(oldBodyPose.rotation()));
            body.setTransform(Transform3d.of(newBodyPosition, oldBodyPose.rotation()));
            body.activate();
            // Reindexing can move the origin when the centre of mass changes.
            // The block world pose is preserved, but the structure pose itself
            // may have shifted; do not interpolate across that re-anchor.
            renderTimeline.reset(pose(), System.nanoTime());
        }
        syncRenderPose();
        StructureBlockHooks.fireBlockChanges(this, previousStates, newVolume);
        this.blockStateSnapshot = StructureBlockHooks.captureBlockStates(newVolume);
        this.volumeContentHash = newVolumeHash;
        this.contentRevision++;
    }

    /**
     * Monotonic content revision. Renderers use it to rebuild a snapshot only
     * when blocks actually changed, including edits mirrored from the
     * auxiliary void level.
     */
    public long contentRevision() {
        return contentRevision;
    }

    /** Monotonic revision for block-entity render data/NBT. */
    public long blockEntityRevision() {
        return blockEntityRevision;
    }

    /** Marks mirrored block-entity data as changed for render snapshots. */
    public void bumpBlockEntityRevision() {
        blockEntityRevision++;
    }

    public void setMaterial(PhysicsMaterial material) {
        body.setMaterial(material);
    }

    public void setKinematic(boolean kinematic) {
        body.setType(kinematic ? BodyType.KINEMATIC : BodyType.DYNAMIC);
    }

    public void applyCentralImpulse(Vector3dc impulse) {
        body.applyCentralImpulse(impulse);
    }

    public void applyImpulseAt(Vector3dc impulse, Vector3dc worldPoint) {
        body.applyImpulseAtPoint(impulse, worldPoint);
    }

    /**
     * Creates a joint between this structure and another structure in the same
     * physics world.
     *
     * <p>Frames, anchors and axes are structure-local metres and are converted
     * to body-local space using the live poses and centre of mass. This is the
     * same operation as
     * {@link io.mikaple.crythst.api.physics.PhysicsPipeline#addConstraint(PhysicsStructure, PhysicsStructure, StructureConstraintConfiguration)}
     * with this structure as side A. Server thread only.</p>
     *
     * @param other  structure B; must belong to the same physics world and be
     *               distinct from this structure
     * @param config joint description
     * @return a live constraint handle
     */
    public StructureConstraintHandle addConstraint(PhysicsStructure other,
                                                   StructureConstraintConfiguration config) {
        if (other == null) {
            throw new NullPointerException("other");
        }
        if (config == null) {
            throw new NullPointerException("config");
        }
        if (other == this || other.body().id() == body.id()) {
            throw new IllegalArgumentException("A constraint needs two distinct structures");
        }
        if (other.world() != world) {
            throw new IllegalArgumentException("Structures belong to different physics worlds");
        }
        if (closed || other.closed()) {
            throw new IllegalArgumentException("Structure is closed");
        }
        final ConstraintDef definition = config.toDefinition(this, other);
        final ConstraintHandle handle = world.addConstraint(definition);
        return new StructureConstraintHandle(world, handle, this, other, config);
    }

    /**
     * Creates a joint between this structure and the static world.
     *
     * <p>Structure-A frames/anchors/axes are structure-local metres;
     * structure-B values in the configuration are world-space. Server thread
     * only.</p>
     *
     * @param config joint description
     * @return a live constraint handle
     */
    public StructureConstraintHandle addConstraintToWorld(
            StructureConstraintConfiguration config) {
        if (config == null) {
            throw new NullPointerException("config");
        }
        if (closed) {
            throw new IllegalArgumentException("Structure is closed");
        }
        final ConstraintDef definition = config.toDefinition(this, null);
        final ConstraintHandle handle = world.addConstraint(definition);
        return new StructureConstraintHandle(world, handle, this, null, config);
    }

    /**
     * Constraints currently involving this structure, as an immutable snapshot.
     *
     * <p>Joints created through the raw physics world are included. The
     * opposite structure is resolved only when the backend handle exposes it;
     * otherwise {@link StructureConstraintHandle#isValid()} and
     * {@link StructureConstraintHandle#involves(PhysicsStructure)} still work.</p>
     */
    public List<StructureConstraintHandle> constraints() {
        final List<StructureConstraintHandle> result = new java.util.ArrayList<>();
        for (ConstraintHandle handle : world.constraints()) {
            if (handle.involves(body)) {
                result.add(new StructureConstraintHandle(world, handle, this, null));
            }
        }
        return List.copyOf(result);
    }

    /**
     * Removes a joint involving this structure.
     *
     * @param constraint handle to remove
     * @return {@code true} when the joint was still live and removed
     */
    public boolean removeConstraint(StructureConstraintHandle constraint) {
        if (constraint == null) {
            throw new NullPointerException("constraint");
        }
        if (!constraint.belongsTo(world) || !constraint.involves(this)) {
            return false;
        }
        if (!constraint.isValid()) {
            return false;
        }
        constraint.remove();
        return true;
    }

    /**
     * Removes every joint involving this structure and returns the number that
     * were live. Normally unnecessary because closing the body also removes its
     * joints, but useful before an explicit rebuild/replacement.
     */
    public int removeAllConstraints() {
        int removed = 0;
        for (StructureConstraintHandle constraint : constraints()) {
            if (constraint.isValid() && constraint.involves(this)) {
                constraint.remove();
                removed++;
            }
        }
        return removed;
    }

    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        invalidateBlockEntityActors();
        world.removeBody(body);
    }

    public boolean closed() {
        return closed;
    }
}
