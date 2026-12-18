package io.mikaple.crythst.api.physics.boundary;

import io.mikaple.crythst.api.world.RegionBounds;
import io.mikaple.crythst.math.Aabb;
import io.mikaple.crythst.math.Transform3d;
import io.mikaple.crythst.physics.body.BodyHandle;
import io.mikaple.crythst.physics.body.BodyType;
import io.mikaple.crythst.physics.query.BodyFilter;
import io.mikaple.crythst.physics.world.PhysicsWorld;
import io.mikaple.crythst.physics.world.StepListener;
import io.mikaple.crythst.physics.world.StepStats;
import org.joml.Vector3d;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

/**
 * Factory and registry for {@link RegionBoundary} constraints.
 *
 * <p>Constraints are backend-independent: they use only {@link PhysicsWorld},
 * {@link BodyHandle} and a {@link StepListener}. Each fixed step records the
 * previous AABB of every matching body and clamps the swept center path
 * against the region. This is a continuous plane constraint, not a final
 * position clamp: a body moving thousands of blocks per step stops at the
 * first boundary it would cross.</p>
 *
 * <p>The controller is attached lazily to the world and removed when its last
 * boundary is removed. It never owns or closes the world. Creation, removal and
 * step processing must run on the server thread that owns the world.</p>
 *
 * <p>Boundaries declared with {@link RegionBoundaryDef.Builder#body(BodyHandle)}
 * or {@link RegionBoundaryDef.Builder#bodies(Collection)} are indexed by body
 * id; {@code beforeStep} then checks only that body's boundary list. Boundaries
 * declared only with a {@link BodyFilter} fall back to testing every body.</p>
 */
public final class RegionBoundaries {
    private static final double EPSILON = 1.0e-12;

    private static final Map<PhysicsWorld, Controller> CONTROLLERS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private RegionBoundaries() {
    }

    /**
     * Adds a constraint to {@code world}. The returned handle removes it.
     */
    public static RegionBoundary add(PhysicsWorld world, RegionBoundaryDef definition) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(definition, "definition");
        if (world.closed()) {
            throw new IllegalStateException("Cannot add a region boundary to a closed physics world");
        }
        final Controller controller;
        synchronized (CONTROLLERS) {
            controller = CONTROLLERS.computeIfAbsent(world, Controller::new);
        }
        return controller.add(definition);
    }

    /** Convenience overload for one body and a WN-ES region. */
    public static RegionBoundary constrain(PhysicsWorld world, RegionBounds region,
                                           BodyHandle body) {
        Objects.requireNonNull(body, "body");
        return add(world, RegionBoundaryDef.builder(region).body(body).build());
    }

    /** Convenience overload for a filtered set of bodies in a WN-ES region. */
    public static RegionBoundary add(PhysicsWorld world, RegionBounds region,
                                     BodyFilter filter) {
        return add(world, RegionBoundaryDef.builder(region).filter(filter).build());
    }

    /** Live boundaries for a world, in creation order. */
    public static List<RegionBoundary> list(PhysicsWorld world) {
        if (world == null) {
            return List.of();
        }
        final Controller controller;
        synchronized (CONTROLLERS) {
            controller = CONTROLLERS.get(world);
        }
        return controller == null ? List.of() : controller.list();
    }

    /** Removes every boundary from a world. */
    public static void clear(PhysicsWorld world) {
        if (world == null) {
            return;
        }
        final Controller controller;
        synchronized (CONTROLLERS) {
            controller = CONTROLLERS.remove(world);
        }
        if (controller != null) {
            controller.close();
        }
    }

    private static final class Controller implements StepListener {
        private final WeakReference<PhysicsWorld> worldRef;
        private final List<Impl> boundaries = new ArrayList<>();
        private final Map<Long, List<Impl>> indexed = new HashMap<>();
        private final List<Impl> filtered = new ArrayList<>();
        private final Map<Long, Previous> previous = new HashMap<>();
        private long nextId = 1L;
        private boolean closed;
        private boolean stepRunning;
        private boolean beforeStepDone;

        private Controller(PhysicsWorld world) {
            this.worldRef = new WeakReference<>(world);
            world.addStepListener(this);
        }

        private synchronized Impl add(RegionBoundaryDef definition) {
            if (closed) {
                throw new IllegalStateException("Region boundary controller is closed");
            }
            final Impl boundary = new Impl(nextId++, definition, this);
            boundaries.add(boundary);
            if (definition.bodyIds().isEmpty()) {
                filtered.add(boundary);
            } else {
                for (long bodyId : definition.bodyIds()) {
                    indexed.computeIfAbsent(bodyId, ignored -> new ArrayList<>(1)).add(boundary);
                }
            }
            // A boundary added during a step may miss this step's beforeStep
            // callback (for example, the controller itself was just created by
            // a pre-physics listener). Seed the previous AABBs so afterStep
            // still has a swept segment to clamp.
            if (!(stepRunning && !beforeStepDone)) {
                capture(boundary);
            }
            return boundary;
        }

        private synchronized void remove(Impl boundary) {
            if (boundary.removed) {
                return;
            }
            boundary.removed = true;
            boundaries.remove(boundary);
            if (boundary.definition.bodyIds().isEmpty()) {
                filtered.remove(boundary);
            } else {
                for (long bodyId : boundary.definition.bodyIds()) {
                    final List<Impl> list = indexed.get(bodyId);
                    if (list == null) {
                        continue;
                    }
                    list.remove(boundary);
                    if (list.isEmpty()) {
                        indexed.remove(bodyId);
                    }
                }
            }
            if (boundaries.isEmpty()) {
                final PhysicsWorld world = worldRef.get();
                if (world != null) {
                    world.removeStepListener(this);
                    synchronized (CONTROLLERS) {
                        if (CONTROLLERS.get(world) == this) {
                            CONTROLLERS.remove(world);
                        }
                    }
                }
            }
        }

        private synchronized List<RegionBoundary> list() {
            return List.copyOf(boundaries);
        }

        private synchronized void close() {
            if (closed) {
                return;
            }
            closed = true;
            for (Impl boundary : boundaries) {
                boundary.removed = true;
            }
            boundaries.clear();
            indexed.clear();
            filtered.clear();
            previous.clear();
            stepRunning = false;
            beforeStepDone = false;
            final PhysicsWorld world = worldRef.get();
            if (world != null) {
                world.removeStepListener(this);
            }
        }

        @Override
        public synchronized void beforeStep(PhysicsWorld world, double fixedTimeStep) {
            stepRunning = true;
            beforeStepDone = false;
            previous.clear();
            if (closed || boundaries.isEmpty()) {
                beforeStepDone = true;
                return;
            }
            for (BodyHandle body : world.bodies()) {
                if (body.removeRequested()) {
                    continue;
                }
                final List<Impl> matched = matchedBoundaries(body);
                if (matched == null || matched.isEmpty()) {
                    continue;
                }
                try {
                    previous.put(body.id(), new Previous(body.obb().toAabb(), matched));
                } catch (RuntimeException ignored) {
                    // A malformed shape must not take down the step listener.
                }
            }
            beforeStepDone = true;
        }

        @Override
        public synchronized void afterStep(PhysicsWorld world, double fixedTimeStep,
                                           StepStats stats) {
            if (closed || previous.isEmpty()) {
                stepRunning = false;
                beforeStepDone = false;
                return;
            }
            for (Map.Entry<Long, Previous> entry : previous.entrySet()) {
                final BodyHandle body = world.body(entry.getKey());
                if (body == null || body.removeRequested() || body.type() == BodyType.STATIC) {
                    continue;
                }
                Aabb current;
                try {
                    current = body.obb().toAabb();
                } catch (RuntimeException ignored) {
                    continue;
                }
                final Previous snapshot = entry.getValue();
                for (Impl boundary : snapshot.boundaries()) {
                    if (!boundary.enabled || boundary.removed) {
                        continue;
                    }
                    current = boundary.constrain(body, snapshot.bounds(), current);
                }
            }
            previous.clear();
            stepRunning = false;
            beforeStepDone = false;
        }

        private List<Impl> matchedBoundaries(BodyHandle body) {
            List<Impl> matched = null;
            final List<Impl> indexedForBody = indexed.get(body.id());
            if (indexedForBody != null) {
                for (Impl boundary : indexedForBody) {
                    if (boundary.enabled && boundary.matches(body)) {
                        if (matched == null) {
                            matched = new ArrayList<>(1);
                        }
                        matched.add(boundary);
                    }
                }
            }
            for (Impl boundary : filtered) {
                if (boundary.enabled && boundary.matches(body)) {
                    if (matched == null) {
                        matched = new ArrayList<>(1);
                    }
                    matched.add(boundary);
                }
            }
            return matched;
        }

        private void capture(Impl boundary) {
            final PhysicsWorld world = worldRef.get();
            if (world == null) {
                return;
            }
            if (!boundary.definition.bodyIds().isEmpty()) {
                for (long bodyId : boundary.definition.bodyIds()) {
                    final BodyHandle body = world.body(bodyId);
                    if (body == null || body.removeRequested()
                            || !boundary.enabled || !boundary.matches(body)) {
                        continue;
                    }
                    try {
                        addPrevious(body.id(), body.obb().toAabb(), boundary);
                    } catch (RuntimeException ignored) {
                        // A malformed shape must not take down the step listener.
                    }
                }
                return;
            }
            for (BodyHandle body : world.bodies()) {
                if (body.removeRequested() || !boundary.enabled || !boundary.matches(body)) {
                    continue;
                }
                try {
                    addPrevious(body.id(), body.obb().toAabb(), boundary);
                } catch (RuntimeException ignored) {
                    // A malformed shape must not take down the step listener.
                }
            }
        }

        private void addPrevious(long bodyId, Aabb bounds, Impl boundary) {
            final Previous existing = previous.get(bodyId);
            if (existing == null) {
                final List<Impl> matched = new ArrayList<>(1);
                matched.add(boundary);
                previous.put(bodyId, new Previous(bounds, matched));
            } else if (!existing.boundaries().contains(boundary)) {
                existing.boundaries().add(boundary);
            }
        }
    }

    private record Previous(Aabb bounds, List<Impl> boundaries) {
    }

    private static final class Impl implements RegionBoundary {
        private final long id;
        private final RegionBoundaryDef definition;
        private final Controller controller;
        private volatile boolean enabled = true;
        private volatile boolean removed;
        private long clampCount;

        private Impl(long id, RegionBoundaryDef definition, Controller controller) {
            this.id = id;
            this.definition = definition;
            this.controller = controller;
        }

        @Override
        public long id() {
            return id;
        }

        @Override
        public Aabb bounds() {
            return definition.bounds();
        }

        @Override
        public boolean hasVerticalBounds() {
            return definition.hasVerticalBounds();
        }

        @Override
        public BodyFilter filter() {
            return definition.filter();
        }

        @Override
        public boolean includeKinematic() {
            return definition.includeKinematic();
        }

        @Override
        public double skin() {
            return definition.skin();
        }

        @Override
        public boolean stopVelocity() {
            return definition.stopVelocity();
        }

        @Override
        public boolean enabled() {
            return enabled;
        }

        @Override
        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        @Override
        public long clampCount() {
            return clampCount;
        }

        @Override
        public boolean removed() {
            return removed;
        }

        @Override
        public void remove() {
            controller.remove(this);
        }

        private boolean matches(BodyHandle body) {
            if (body == null) {
                return false;
            }
            final BodyType type = body.type();
            if (type == BodyType.STATIC
                    || (type == BodyType.KINEMATIC && !includeKinematic())) {
                return false;
            }
            if (!definition.bodyIds().isEmpty() && !definition.bodyIds().contains(body.id())) {
                return false;
            }
            try {
                return filter().test(body);
            } catch (RuntimeException ignored) {
                return false;
            }
        }

        private Aabb constrain(BodyHandle body, Aabb previous, Aabb current) {
            final Aabb region = definition.bounds();
            final boolean vertical = definition.hasVerticalBounds();
            final double skin = definition.skin();
            // Fast path: most constrained bodies are already inside and never
            // touch a plane. Avoid the sweep arrays and optional AABB rebuild.
            if (inside(previous, region, vertical, skin)
                    && inside(current, region, vertical, skin)) {
                return current;
            }
            final Vector3d prevCenter = previous.center();
            final Vector3d endCenter = current.center();
            final Vector3d prevHalf = previous.halfExtents();
            final Vector3d endHalf = current.halfExtents();
            final double[] start = {prevCenter.x, prevCenter.y, prevCenter.z};
            final double[] end = {endCenter.x, endCenter.y, endCenter.z};
            final double[] prevH = {prevHalf.x, prevHalf.y, prevHalf.z};
            final double[] endH = {endHalf.x, endHalf.y, endHalf.z};
            final double[] lo = new double[3];
            final double[] hi = new double[3];
            final double[] axisT = {1.0, 1.0, 1.0};
            final int[] side = new int[3];
            final boolean[] oversized = new boolean[3];
            final double[] finalCenter = {end[0], end[1], end[2]};
            final double[] regionMin = {
                    region.min().x, region.min().y, region.min().z
            };
            final double[] regionMax = {
                    region.max().x, region.max().y, region.max().z
            };
            double earliest = 1.0;

            for (int axis = 0; axis < 3; axis++) {
                if (axis == 1 && !vertical) {
                    continue;
                }
                final double half = Math.max(prevH[axis], endH[axis]) + skin;
                lo[axis] = regionMin[axis] + half;
                hi[axis] = regionMax[axis] - half;
                if (lo[axis] > hi[axis]) {
                    oversized[axis] = true;
                    side[axis] = 2;
                    axisT[axis] = 0.0;
                    finalCenter[axis] = (regionMin[axis] + regionMax[axis]) * 0.5;
                    earliest = 0.0;
                    continue;
                }
                if (start[axis] < lo[axis]) {
                    side[axis] = -1;
                    axisT[axis] = 0.0;
                    earliest = 0.0;
                } else if (start[axis] > hi[axis]) {
                    side[axis] = 1;
                    axisT[axis] = 0.0;
                    earliest = 0.0;
                } else if (end[axis] < lo[axis]) {
                    side[axis] = -1;
                    axisT[axis] = (lo[axis] - start[axis]) / (end[axis] - start[axis]);
                    earliest = Math.min(earliest, axisT[axis]);
                } else if (end[axis] > hi[axis]) {
                    side[axis] = 1;
                    axisT[axis] = (hi[axis] - start[axis]) / (end[axis] - start[axis]);
                    earliest = Math.min(earliest, axisT[axis]);
                }
            }

            if (earliest >= 1.0) {
                return current;
            }

            for (int axis = 0; axis < 3; axis++) {
                if (axis == 1 && !vertical) {
                    finalCenter[axis] = end[axis];
                    continue;
                }
                if (side[axis] == 2) {
                    finalCenter[axis] = (regionMin[axis] + regionMax[axis]) * 0.5;
                } else if (side[axis] != 0 && axisT[axis] <= earliest + EPSILON) {
                    finalCenter[axis] = side[axis] < 0 ? lo[axis] : hi[axis];
                } else {
                    finalCenter[axis] = start[axis]
                            + (end[axis] - start[axis]) * earliest;
                    if (!oversized[axis]) {
                        finalCenter[axis] = Math.max(lo[axis],
                                Math.min(hi[axis], finalCenter[axis]));
                    }
                }
            }

            final Vector3d currentCenter = current.center();
            final double dx = finalCenter[0] - currentCenter.x;
            final double dy = finalCenter[1] - currentCenter.y;
            final double dz = finalCenter[2] - currentCenter.z;
            final boolean moved = dx * dx + dy * dy + dz * dz > EPSILON * EPSILON;
            if (moved) {
                final Transform3d transform = body.transform();
                // `finalCenter` is the AABB centre. A compound shape's local
                // bounds need not be centred on the body origin, so apply the
                // AABB delta to the transform position instead of replacing
                // the transform position with the AABB centre.
                body.setTransform(Transform3d.of(
                        new Vector3d(transform.position()).add(dx, dy, dz),
                        transform.rotation()));
                body.activate();
            }

            boolean velocityChanged = false;
            if (definition.stopVelocity()) {
                final Vector3d velocity = body.linearVelocity();
                for (int axis = 0; axis < 3; axis++) {
                    if (axis == 1 && !vertical) {
                        continue;
                    }
                    final boolean active = oversized[axis]
                            || (side[axis] != 0 && axisT[axis] <= earliest + EPSILON);
                    if (!active) {
                        continue;
                    }
                    if (side[axis] < 0) {
                        if (component(velocity, axis) < 0.0) {
                            setComponent(velocity, axis, 0.0);
                            velocityChanged = true;
                        }
                    } else if (side[axis] > 0) {
                        if (component(velocity, axis) > 0.0) {
                            setComponent(velocity, axis, 0.0);
                            velocityChanged = true;
                        }
                    } else if (oversized[axis] && component(velocity, axis) != 0.0) {
                        setComponent(velocity, axis, 0.0);
                        velocityChanged = true;
                    }
                }
                if (velocityChanged) {
                    body.setLinearVelocity(velocity);
                }
            }

            if (moved || velocityChanged || oversized[0] || oversized[1] || oversized[2]) {
                clampCount++;
            }
            return moved ? body.obb().toAabb() : current;
        }

        private static boolean inside(Aabb box, Aabb region,
                                      boolean vertical, double skin) {
            final Vector3d min = box.min();
            final Vector3d max = box.max();
            final Vector3d regionMin = region.min();
            final Vector3d regionMax = region.max();
            if (min.x < regionMin.x + skin || max.x > regionMax.x - skin
                    || min.z < regionMin.z + skin || max.z > regionMax.z - skin) {
                return false;
            }
            return !vertical
                    || (min.y >= regionMin.y + skin && max.y <= regionMax.y - skin);
        }

        private static double component(Vector3d vector, int axis) {
            return switch (axis) {
                case 0 -> vector.x;
                case 1 -> vector.y;
                default -> vector.z;
            };
        }

        private static void setComponent(Vector3d vector, int axis, double value) {
            switch (axis) {
                case 0 -> vector.x = value;
                case 1 -> vector.y = value;
                default -> vector.z = value;
            }
        }
    }
}
