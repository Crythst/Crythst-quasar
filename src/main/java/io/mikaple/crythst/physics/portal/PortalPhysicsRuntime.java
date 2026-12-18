package io.mikaple.crythst.physics.portal;

import io.mikaple.crythst.math.Transform3d;
import io.mikaple.crythst.physics.body.BodyDef;
import io.mikaple.crythst.physics.body.BodyHandle;
import io.mikaple.crythst.physics.body.BodyType;
import io.mikaple.crythst.physics.query.BodyFilter;
import io.mikaple.crythst.physics.query.RayHit;
import io.mikaple.crythst.physics.query.RayQuery;
import io.mikaple.crythst.physics.shape.CompoundShape;
import io.mikaple.crythst.physics.shape.PhysicsShape;
import io.mikaple.crythst.physics.structure.PhysicsStructure;
import io.mikaple.crythst.physics.world.PhysicsWorld;
import io.mikaple.crythst.physics.world.StepListener;
import io.mikaple.crythst.physics.world.StepStats;
import io.mikaple.crythst.physics.world.TerrainBody;
import org.joml.Quaterniond;
import org.joml.Vector2d;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Per-physics-world portal runtime for rigid bodies.
 *
 * <p>It records every body pose before a fixed physics step and sweeps the body
 * centre across open, linked portal openings after the step. Transfers are
 * applied in the same fixed step and repeat for immediate portal-in-portal
 * exits, bounded by {@link #setMaxTransfersPerTick(int)}. It also provides
 * portal-continued raycasts and cuts convex bodies when a portal closes.</p>
 *
 * <p>All interactions go through {@link PhysicsWorld}/{@link BodyHandle}, so the
 * runtime respects the backend's origin rebasing and keeps every created piece
 * registered with the world. Entity and player traversal remains in
 * {@link PortalTeleporter}; this runtime owns rigid bodies only.</p>
 */
public final class PortalPhysicsRuntime implements StepListener, AutoCloseable {
    private final PhysicsWorld world;
    private final PortalPhysicsSource source;
    private final Map<Long, Transform3d> preStep = new HashMap<>();
    private final Map<Long, Map<UUID, Long>> cooldowns = new HashMap<>();
    private final List<PortalCutListener> cutListeners = new CopyOnWriteArrayList<>();
    private final List<PortalTraversalListener> traversalListeners = new CopyOnWriteArrayList<>();

    private long tick;
    private int cooldownTicks = PortalTeleporter.COOLDOWN_TICKS;
    private int maxTransfersPerTick = 8;
    private int maxRaycastDepth = 8;
    private double exitOffset = PortalTeleporter.EXIT_OFFSET;
    private boolean transformGravity = true;
    private boolean cutStaticBodies = false;
    private boolean cutStructures = true;
    private boolean closed;

    /**
     * Creates and registers a runtime on {@code world}.
     */
    public PortalPhysicsRuntime(PhysicsWorld world, PortalPhysicsSource source) {
        this(world, source, true);
    }

    /**
     * Creates a runtime. When {@code autoRegister} is {@code false} the caller
     * drives {@link #beforeStep} and {@link #afterStep} explicitly (used by
     * {@code LevelPhysics} so traversal runs inside its existing step listener
     * ordering).
     */
    public PortalPhysicsRuntime(PhysicsWorld world, PortalPhysicsSource source,
                                boolean autoRegister) {
        this.world = Objects.requireNonNull(world, "world");
        this.source = Objects.requireNonNull(source, "source");
        if (autoRegister) {
            world.addStepListener(this);
        }
    }

    public PhysicsWorld world() {
        return world;
    }

    public PortalPhysicsSource source() {
        return source;
    }

    // ------------------------------------------------------------------
    // Configuration
    // ------------------------------------------------------------------

    public int cooldownTicks() {
        return cooldownTicks;
    }

    public void setCooldownTicks(int cooldownTicks) {
        if (cooldownTicks < 0) {
            throw new IllegalArgumentException("cooldownTicks must be >= 0");
        }
        this.cooldownTicks = cooldownTicks;
    }

    public int maxTransfersPerTick() {
        return maxTransfersPerTick;
    }

    public void setMaxTransfersPerTick(int maxTransfersPerTick) {
        if (maxTransfersPerTick < 1) {
            throw new IllegalArgumentException("maxTransfersPerTick must be >= 1");
        }
        this.maxTransfersPerTick = maxTransfersPerTick;
    }

    public int maxRaycastDepth() {
        return maxRaycastDepth;
    }

    public void setMaxRaycastDepth(int maxRaycastDepth) {
        if (maxRaycastDepth < 0) {
            throw new IllegalArgumentException("maxRaycastDepth must be >= 0");
        }
        this.maxRaycastDepth = maxRaycastDepth;
    }

    public double exitOffset() {
        return exitOffset;
    }

    public void setExitOffset(double exitOffset) {
        if (!(exitOffset >= 0.0) || !Double.isFinite(exitOffset)) {
            throw new IllegalArgumentException("exitOffset must be finite and >= 0");
        }
        this.exitOffset = exitOffset;
    }

    public boolean transformGravity() {
        return transformGravity;
    }

    public void setTransformGravity(boolean transformGravity) {
        this.transformGravity = transformGravity;
    }

    public boolean cutStaticBodies() {
        return cutStaticBodies;
    }

    public void setCutStaticBodies(boolean cutStaticBodies) {
        this.cutStaticBodies = cutStaticBodies;
    }

    public boolean cutStructures() {
        return cutStructures;
    }

    /**
     * Whether closing a portal may split a {@link PhysicsStructure}. Structure
     * cuts use the structure-level split path (block grid, cut-plane collider,
     * client snapshot and cut-face renderer), not the raw body cutter.
     */
    public void setCutStructures(boolean cutStructures) {
        this.cutStructures = cutStructures;
    }

    public void addCutListener(PortalCutListener listener) {
        cutListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    public void removeCutListener(PortalCutListener listener) {
        cutListeners.remove(listener);
    }

    public void addTraversalListener(PortalTraversalListener listener) {
        traversalListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    public void removeTraversalListener(PortalTraversalListener listener) {
        traversalListeners.remove(listener);
    }

    public void clearCooldowns() {
        cooldowns.clear();
    }

    // ------------------------------------------------------------------
    // Step traversal
    // ------------------------------------------------------------------

    @Override
    public void beforeStep(PhysicsWorld steppedWorld, double fixedTimeStep) {
        if (closed) {
            return;
        }
        final Map<Long, Transform3d> captured = new HashMap<>();
        for (BodyHandle body : steppedWorld.bodies()) {
            if (body == null || body.removeRequested() || !body.inWorld()) {
                continue;
            }
            captured.put(body.id(), body.transform());
        }
        preStep.clear();
        preStep.putAll(captured);
    }

    @Override
    public void afterStep(PhysicsWorld steppedWorld, double fixedTimeStep, StepStats stats) {
        if (closed) {
            return;
        }
        tick++;
        processTraversal();
    }

    private void processTraversal() {
        final List<Portal> portals = List.copyOf(source.portals());
        if (portals.isEmpty()) {
            return;
        }
        pruneCooldowns();
        final Map<UUID, Portal> byId = new HashMap<>();
        for (Portal portal : portals) {
            byId.put(portal.id(), portal);
        }
        for (BodyHandle body : List.copyOf(world.bodies())) {
            if (closed || !isTraveller(body)) {
                continue;
            }
            final Transform3d current = body.transform();
            final Transform3d previous = preStep.get(body.id());
            final Vector3d previousPosition = previous == null
                    ? current.position() : previous.position();
            processBody(body, previousPosition, current.position(), portals, byId);
        }
    }

    private boolean isTraveller(BodyHandle body) {
        if (body == null || body.removeRequested() || !body.inWorld()
                || body.type() == BodyType.STATIC
                || body.userData() == TerrainBody.INSTANCE) {
            return false;
        }
        return !(body.userData() instanceof PhysicsStructure structure) || !structure.closed();
    }

    private void processBody(BodyHandle body, Vector3dc previousPosition,
                             Vector3dc currentPosition, List<Portal> portals,
                             Map<UUID, Portal> byId) {
        final Transform3d initial = body.transform();
        Vector3d curPos = new Vector3d(currentPosition);
        Quaterniond curRot = new Quaterniond(initial.rotation());
        Vector3d segStart = new Vector3d(previousPosition);
        Vector3d segEnd = new Vector3d(curPos);

        int transfers = 0;
        while (transfers < maxTransfersPerTick
                && !closed
                && body.inWorld()
                && !body.removeRequested()) {
            final Candidate candidate = findCandidate(body, segStart, segEnd, portals, byId);
            if (candidate == null) {
                break;
            }
            final Portal entry = candidate.portal;
            final Portal exit = candidate.exit;
            final PortalPlane entryPlane = candidate.entryPlane;
            final PortalPlane exitPlane = candidate.exitPlane;
            final PortalTransform transform = PortalTransform.between(entryPlane, exitPlane);

            final Vector3d newPos = transform.transformPoint(curPos);
            final Quaterniond newRot = transform.transformRotation(curRot);
            final Vector3d linear = transform.transformDirection(body.linearVelocity());
            final Vector3d angular = transform.transformDirection(body.angularVelocity());

            // Keep the body just outside the exit plane to prevent immediate re-entry.
            final Vector3d exitLocal = exitPlane.local(newPos);
            double side = Math.signum(exitLocal.z());
            if (side == 0.0) {
                side = Math.signum(candidate.crossing.after());
            }
            if (side == 0.0) {
                side = 1.0;
            }
            final double needed = exitOffset - Math.abs(exitLocal.z());
            final Vector3d push = needed > 0.0
                    ? new Vector3d(exitPlane.normal()).mul(side * needed)
                    : new Vector3d();
            newPos.add(push);

            final Vector3d exitCarrierVelocity = source.carrierVelocity(
                    exit, new Vector3d(newPos));
            if (exitCarrierVelocity.lengthSquared() > 1.0e-6) {
                linear.add(exitCarrierVelocity);
            }
            final Vector3d gravityOverride = transformGravity ? body.gravityOverride() : null;
            final Vector3d transformedGravity = gravityOverride == null ? null
                    : transform.transformDirection(gravityOverride);

            final PhysicsStructure structure = body.userData() instanceof PhysicsStructure s
                    && !s.closed() ? s : null;
            if (structure != null) {
                final Transform3d pose = structure.pose();
                final Vector3d position = transform.transformPoint(pose.position()).add(push);
                final Quaterniond rotation = transform.transformRotation(pose.rotation());
                structure.teleport(Transform3d.of(position, rotation));
            } else {
                body.teleport(Transform3d.of(newPos, newRot));
            }
            body.setLinearVelocity(linear);
            body.setAngularVelocity(angular);
            if (transformedGravity != null) {
                body.setGravityOverride(transformedGravity);
            }
            body.activate();

            curPos = newPos;
            curRot = newRot;
            // Continue the swept segment through the portal for portal-in-portal
            // and coincident exit/entry configurations.
            segStart = transform.transformPoint(segStart);
            segEnd = transform.transformPoint(segEnd);

            markCooled(body.id(), entry);
            markCooled(body.id(), exit);
            transfers++;
            for (PortalTraversalListener listener : traversalListeners) {
                listener.onTraverse(body, entry, exit, new Vector3d(curPos));
            }
        }

        if (transfers > 0 && body.inWorld() && !body.removeRequested()) {
            preStep.put(body.id(), body.transform());
        }
    }

    private Candidate findCandidate(BodyHandle body, Vector3dc from, Vector3dc to,
                                    List<Portal> portals, Map<UUID, Portal> byId) {
        Portal bestPortal = null;
        Portal bestExit = null;
        PortalPlane bestEntryPlane = null;
        PortalPlane bestExitPlane = null;
        PortalCrossing.Crossing bestCrossing = null;
        double bestT = Double.POSITIVE_INFINITY;

        for (Portal portal : portals) {
            final UUID linked = portal.linkedPortalId();
            if (linked == null) {
                continue;
            }
            final Portal exit = byId.get(linked);
            if (exit == null || exit.id().equals(portal.id())) {
                continue;
            }
            if (isCarrier(body, portal) || isCarrier(body, exit)) {
                continue;
            }
            if (isCooled(body.id(), portal)) {
                continue;
            }
            final PortalPlane entryPlane = source.planeOf(portal);
            final PortalShape entryShape = source.shapeOf(portal);
            final PortalCrossing.Crossing crossing =
                    PortalCrossing.findCrossing(entryShape, from, to);
            if (crossing == null || !crossing.inside()) {
                continue;
            }
            final double before = entryPlane.signedDistance(from);
            final double after = entryPlane.signedDistance(to);
            final double denominator = before - after;
            if (Math.abs(denominator) < 1.0e-12) {
                continue;
            }
            final double t = before / denominator;
            if (!(t >= 0.0) || t > 1.0 + 1.0e-9) {
                continue;
            }
            if (t < bestT) {
                bestT = t;
                bestPortal = portal;
                bestExit = exit;
                bestEntryPlane = entryPlane;
                bestExitPlane = source.planeOf(exit);
                bestCrossing = crossing;
            }
        }
        return bestPortal == null ? null
                : new Candidate(bestPortal, bestExit, bestEntryPlane,
                        bestExitPlane, bestCrossing);
    }

    private static boolean isCarrier(BodyHandle body, Portal portal) {
        final PortalAnchor anchor = portal.anchor();
        return anchor != null && anchor.matches(body.id());
    }

    private void markCooled(long bodyId, Portal portal) {
        cooldowns.computeIfAbsent(bodyId, ignored -> new HashMap<>())
                .put(portal.id(), tick + cooldownTicks);
    }

    private boolean isCooled(long bodyId, Portal portal) {
        final Map<UUID, Long> bodyCooldowns = cooldowns.get(bodyId);
        if (bodyCooldowns == null) {
            return false;
        }
        final Long until = bodyCooldowns.get(portal.id());
        return until != null && tick < until;
    }

    private void pruneCooldowns() {
        cooldowns.entrySet().removeIf(entry -> {
            entry.getValue().entrySet().removeIf(p -> tick >= p.getValue());
            return entry.getValue().isEmpty();
        });
    }

    private record Candidate(Portal portal, Portal exit, PortalPlane entryPlane,
                             PortalPlane exitPlane, PortalCrossing.Crossing crossing) {
    }

    // ------------------------------------------------------------------
    // Cutting / closing
    // ------------------------------------------------------------------

    /**
     * Cuts every eligible body currently straddling the portal opening.
     *
     * @return the cuts performed, in world body iteration order
     */
    public List<PortalCut> cutBodiesAtPortal(Portal portal) {
        ensureOpen();
        Objects.requireNonNull(portal, "portal");
        final PortalPlane plane = source.planeOf(portal);
        final PortalShape opening = source.shapeOf(portal);
        final List<PortalCut> cuts = new ArrayList<>();
        for (BodyHandle body : List.copyOf(world.bodies())) {
            if (body == null || body.removeRequested() || !body.inWorld()) {
                continue;
            }
            if (isCarrier(body, portal)) {
                continue;
            }
            final boolean staticBody = body.type() == BodyType.STATIC;
            if (staticBody && !cutStaticBodies) {
                continue;
            }
            if (body.userData() instanceof PhysicsStructure) {
                // Structure cuts use the structure-level splitter so block
                // snapshots, rendering and network sync stay coherent.
                continue;
            }
            final PortalCut cut = tryCutBody(portal, plane, opening, body, staticBody);
            if (cut == null) {
                continue;
            }
            cuts.add(cut);
            for (PortalCutListener listener : cutListeners) {
                listener.onBodyCut(cut);
            }
        }
        return List.copyOf(cuts);
    }

    private PortalCut tryCutBody(Portal portal, PortalPlane plane, PortalShape opening,
                                 BodyHandle original, boolean staticBody) {
        final PhysicsShape shape = original.shape();
        if (shape == null) {
            return null;
        }
        final Transform3d pose = original.transform();
        final Vector3d originalPosition = pose.position();
        final Quaterniond originalRotation = new Quaterniond(pose.rotation());
        final Quaterniond inverse = new Quaterniond(originalRotation).conjugate();
        final Vector3d localOrigin = new Vector3d(plane.origin())
                .sub(originalPosition).rotate(inverse);
        final Vector3d localNormal = new Vector3d(plane.normal()).rotate(inverse);

        final ShapeSplitter.Split split = ShapeSplitter.split(shape, localOrigin, localNormal);
        if (split.positive == null || split.negative == null) {
            return null;
        }

        final List<Vector3d> sectionWorld = new ArrayList<>(split.section.size());
        for (Vector3d local : split.section) {
            sectionWorld.add(new Vector3d(local).rotate(originalRotation).add(originalPosition));
        }
        if (!sectionOverlapsPortal(plane, opening, sectionWorld)) {
            return null;
        }

        final double totalVolume = split.positive.volume + split.negative.volume;
        final double mass = staticBody ? 0.0 : original.mass();
        final boolean kinematic = !staticBody && original.type() == BodyType.KINEMATIC;
        final BodyType pieceType = staticBody ? BodyType.STATIC
                : (kinematic ? BodyType.KINEMATIC : BodyType.DYNAMIC);
        final double positiveMass = staticBody || kinematic
                ? 0.0 : mass * split.positive.volume / totalVolume;
        final double negativeMass = staticBody || kinematic
                ? 0.0 : mass * split.negative.volume / totalVolume;

        final BodyHandle positive = createPiece(original, split.positive, originalPosition,
                originalRotation, positiveMass, pieceType);
        final BodyHandle negative = createPiece(original, split.negative, originalPosition,
                originalRotation, negativeMass, pieceType);
        world.removeBody(original);
        preStep.remove(original.id());
        return new PortalCut(portal, original, positive, negative);
    }

    private BodyHandle createPiece(BodyHandle original, ShapeSplitter.Piece piece,
                                   Vector3dc originalPosition, Quaterniond originalRotation,
                                   double mass, BodyType pieceType) {
        final Vector3d offset = new Vector3d(piece.centroid).rotate(originalRotation);
        final Vector3d worldCentroid = new Vector3d(originalPosition).add(offset);
        final Vector3d velocity = new Vector3d(original.linearVelocity());
        final Vector3d angular = new Vector3d(original.angularVelocity());
        velocity.add(new Vector3d(angular).cross(offset));

        final BodyDef.Builder builder = BodyDef.builder(piece.shape, pieceType)
                .transform(Transform3d.of(worldCentroid, new Quaterniond(originalRotation)))
                .material(original.material())
                .filter(original.filter())
                .damping(original.linearDamping(), original.angularDamping())
                .ccd(original.ccd())
                .ccdRadius(original.ccdRadius())
                .allowSleep(original.allowSleep())
                .linearFactor(original.linearFactor())
                .angularFactor(original.angularFactor())
                .gravityScale(original.gravityScale())
                .linearVelocity(velocity)
                .angularVelocity(angular)
                .contactResponse(original.contactResponse())
                .userData(original.userData());
        final Vector3d gravityOverride = original.gravityOverride();
        if (gravityOverride != null) {
            builder.gravityOverride(gravityOverride);
        }
        if (pieceType == BodyType.DYNAMIC) {
            builder.mass(mass > 0.0 ? mass : 1.0e-6);
        }
        return world.createBody(builder.build());
    }

    /**
     * Returns whether a convex section (world-space points on the portal
     * plane) overlaps the portal's opening shape. Used by both raw body cuts
     * and structure-level cuts.
     */
    public static boolean sectionOverlapsPortal(PortalPlane plane, PortalShape opening,
                                                List<Vector3d> sectionWorld) {
        if (sectionWorld.isEmpty()) {
            return false;
        }
        final List<double[]> points = new ArrayList<>(sectionWorld.size());
        for (Vector3d world : sectionWorld) {
            final Vector3d local = plane.local(world);
            if (Math.abs(local.z) > 1.0e-3) {
                continue;
            }
            points.add(new double[]{local.x, local.y});
        }
        if (points.isEmpty()) {
            return false;
        }
        final List<double[]> hull = convexHull2D(points);
        if (hull.size() < 3) {
            for (double[] point : points) {
                if (opening.containsLocal(point[0], point[1])) {
                    return true;
                }
            }
            return false;
        }
        final List<Vector2d> outline = opening.outline();
        final List<double[]> opener = new ArrayList<>(outline.size());
        for (Vector2d point : outline) {
            opener.add(new double[]{point.x, point.y});
        }
        return convexOverlap(hull, opener);
    }

    private static List<double[]> convexHull2D(List<double[]> input) {
        final List<double[]> points = new ArrayList<>();
        for (double[] p : input) {
            boolean duplicate = false;
            for (double[] q : points) {
                if (Math.abs(p[0] - q[0]) < 1.0e-9 && Math.abs(p[1] - q[1]) < 1.0e-9) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                points.add(new double[]{p[0], p[1]});
            }
        }
        points.sort(Comparator.<double[]>comparingDouble(p -> p[0])
                .thenComparingDouble(p -> p[1]));
        if (points.size() <= 2) {
            return points;
        }
        final List<double[]> hull = new ArrayList<>();
        for (double[] p : points) {
            while (hull.size() >= 2 && cross2D(hull.get(hull.size() - 2),
                    hull.get(hull.size() - 1), p) <= 1.0e-12) {
                hull.removeLast();
            }
            hull.add(p);
        }
        final int lowerSize = hull.size();
        for (int i = points.size() - 2; i >= 0; i--) {
            final double[] p = points.get(i);
            while (hull.size() > lowerSize && cross2D(hull.get(hull.size() - 2),
                    hull.get(hull.size() - 1), p) <= 1.0e-12) {
                hull.removeLast();
            }
            hull.add(p);
        }
        hull.removeLast();
        return hull;
    }

    private static double cross2D(double[] origin, double[] a, double[] b) {
        return (a[0] - origin[0]) * (b[1] - origin[1])
                - (a[1] - origin[1]) * (b[0] - origin[0]);
    }

    private static boolean convexOverlap(List<double[]> a, List<double[]> b) {
        return !separatedOnAxis(a, b) && !separatedOnAxis(b, a);
    }

    private static boolean separatedOnAxis(List<double[]> source, List<double[]> other) {
        for (int i = 0; i < source.size(); i++) {
            final double[] p = source.get(i);
            final double[] q = source.get((i + 1) % source.size());
            final double nx = -(q[1] - p[1]);
            final double ny = q[0] - p[0];
            final double lengthSquared = nx * nx + ny * ny;
            if (lengthSquared < 1.0e-18) {
                continue;
            }
            double minA = Double.POSITIVE_INFINITY;
            double maxA = Double.NEGATIVE_INFINITY;
            for (double[] point : source) {
                final double projection = point[0] * nx + point[1] * ny;
                minA = Math.min(minA, projection);
                maxA = Math.max(maxA, projection);
            }
            double minB = Double.POSITIVE_INFINITY;
            double maxB = Double.NEGATIVE_INFINITY;
            for (double[] point : other) {
                final double projection = point[0] * nx + point[1] * ny;
                minB = Math.min(minB, projection);
                maxB = Math.max(maxB, projection);
            }
            final double slack = 1.0e-7 * Math.sqrt(lengthSquared);
            if (maxA < minB - slack || maxB < minA - slack) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Portal-continued raycasting
    // ------------------------------------------------------------------

    /** Casts a ray from {@code from} to {@code to}, continuing through portals. */
    public PortalRayHit raycast(Vector3dc from, Vector3dc to) {
        return raycast(from, to, maxRaycastDepth);
    }

    public PortalRayHit raycast(Vector3dc from, Vector3dc to, int depthLimit) {
        ensureOpen();
        if (from == null || to == null) {
            return null;
        }
        final Vector3d start = new Vector3d(from);
        final Vector3d end = new Vector3d(to);
        final double totalLength = new Vector3d(end).sub(start).length();
        if (totalLength < 1.0e-9) {
            return null;
        }
        final List<Portal> portals = List.copyOf(source.portals());
        final Map<UUID, Portal> byId = new HashMap<>();
        for (Portal portal : portals) {
            byId.put(portal.id(), portal);
        }
        return raycastSegment(start, end, 0, Math.max(0, depthLimit),
                new HashSet<>(), new ArrayList<>(), 0.0, totalLength, portals, byId);
    }

    public PortalRayHit raycastDirection(Vector3dc origin, Vector3dc direction,
                                         double maxDistance) {
        if (origin == null || direction == null
                || direction.lengthSquared() < 1.0e-18
                || !(maxDistance > 0.0) || !Double.isFinite(maxDistance)) {
            return null;
        }
        final Vector3d unit = new Vector3d(direction).normalize();
        return raycast(origin, new Vector3d(origin).fma(maxDistance, unit));
    }

    private PortalRayHit raycastSegment(Vector3d from, Vector3d to, int depth, int depthLimit,
                                        Set<UUID> visited, List<Portal> chain,
                                        double distanceSoFar, double totalLength,
                                        List<Portal> portals, Map<UUID, Portal> byId) {
        final List<RayHit> hits = world.raycast(new RayQuery(from, to, BodyFilter.ALL));
        double collisionT = Double.POSITIVE_INFINITY;
        io.mikaple.crythst.physics.body.BodyHandle collisionBody = null;
        Vector3d collisionPoint = null;
        Vector3d collisionNormal = null;
        for (RayHit hit : hits) {
            final double fraction = hit.fraction();
            if (!(fraction >= 0.0) || fraction > 1.0) {
                continue;
            }
            if (fraction < collisionT) {
                collisionT = fraction;
                collisionBody = hit.body();
                collisionPoint = hit.point();
                collisionNormal = hit.normal();
            }
        }

        Portal bestPortal = null;
        Portal bestExit = null;
        PortalPlane bestPlane = null;
        PortalCrossing.Crossing bestCrossing = null;
        double portalT = Double.POSITIVE_INFINITY;
        if (depth < depthLimit) {
            for (Portal portal : portals) {
                final UUID linked = portal.linkedPortalId();
                if (linked == null) {
                    continue;
                }
                final Portal exit = byId.get(linked);
                if (exit == null || exit.id().equals(portal.id())
                        || visited.contains(portal.id())
                        || visited.contains(exit.id())) {
                    continue;
                }
                final PortalShape shape = source.shapeOf(portal);
                final PortalCrossing.Crossing crossing =
                        PortalCrossing.findCrossing(shape, from, to);
                if (crossing == null || !crossing.inside()) {
                    continue;
                }
                final PortalPlane plane = shape.plane();
                final double before = plane.signedDistance(from);
                final double after = plane.signedDistance(to);
                final double denominator = before - after;
                if (Math.abs(denominator) < 1.0e-12) {
                    continue;
                }
                final double t = before / denominator;
                if (!(t >= 0.0) || t > 1.0 + 1.0e-9) {
                    continue;
                }
                if (t < portalT) {
                    portalT = t;
                    bestPortal = portal;
                    bestExit = exit;
                    bestPlane = plane;
                    bestCrossing = crossing;
                }
            }
        }

        final double segmentLength = new Vector3d(to).sub(from).length();
        final boolean collisionFirst = collisionBody != null
                && (bestPortal == null || collisionT <= portalT + 1.0e-5);
        if (collisionFirst) {
            final double distance = distanceSoFar + collisionT * segmentLength;
            return new PortalRayHit(collisionBody, collisionPoint, collisionNormal,
                    distance / totalLength, distance, chain);
        }
        if (bestPortal == null) {
            return null;
        }

        final PortalTransform transform = PortalTransform.between(
                bestPlane, source.planeOf(bestExit));
        final Vector3d crossingPoint = bestCrossing.point();
        final Vector3d transformedCross = transform.transformPoint(crossingPoint);
        final Vector3d transformedTo = transform.transformPoint(to);
        final double remainingLength = new Vector3d(transformedTo)
                .sub(transformedCross).length();
        if (remainingLength <= 1.0e-9) {
            return null;
        }
        final double distanceToPortal = distanceSoFar + portalT * segmentLength;
        visited.add(bestPortal.id());
        visited.add(bestExit.id());
        chain.add(bestPortal);
        if (!bestExit.id().equals(bestPortal.id())) {
            chain.add(bestExit);
        }
        return raycastSegment(transformedCross, transformedTo, depth + 1, depthLimit,
                visited, chain, distanceToPortal, totalLength, portals, byId);
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    public boolean closed() {
        return closed;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        world.removeStepListener(this);
        preStep.clear();
        cooldowns.clear();
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("PortalPhysicsRuntime is closed");
        }
    }
}
