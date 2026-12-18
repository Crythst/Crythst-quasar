package io.mikaple.crythst.physics.portal;

import io.mikaple.crythst.math.Transform3d;
import io.mikaple.crythst.physics.shape.Axis;
import io.mikaple.crythst.physics.shape.BoxShape;
import io.mikaple.crythst.physics.shape.CapsuleShape;
import io.mikaple.crythst.physics.shape.CompoundShape;
import io.mikaple.crythst.physics.shape.ConvexHullShape;
import io.mikaple.crythst.physics.shape.CylinderShape;
import io.mikaple.crythst.physics.shape.PhysicsShape;
import io.mikaple.crythst.physics.shape.PlaneShape;
import io.mikaple.crythst.physics.shape.SphereShape;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits convex (and compound-of-convex) Crythst shapes with a plane.
 *
 * <p>Each returned piece's shape is recentered at its volume centroid, and
 * {@link Piece#centroid} gives that centroid in the input shape's local space.
 * Non-polyhedral convex primitives (sphere, capsule, cylinder) are approximated
 * by sample points, so their cut pieces become convex hulls.</p>
 */
public final class ShapeSplitter {
    private static final double EPS = 1.0e-6;
    private static final double MIN_VOLUME = 1.0e-9;

    private ShapeSplitter() {
    }

    public static final class Piece {
        public final PhysicsShape shape;
        public final Vector3d centroid;
        public final double volume;

        Piece(PhysicsShape shape, Vector3d centroid, double volume) {
            this.shape = shape;
            this.centroid = new Vector3d(centroid);
            this.volume = volume;
        }
    }

    public static final class Split {
        public final Piece positive;
        public final Piece negative;
        /** Intersection points lying on the cutting plane, in input local space. */
        public final List<Vector3d> section;

        Split(Piece positive, Piece negative, List<Vector3d> section) {
            this.positive = positive;
            this.negative = negative;
            this.section = section;
        }
    }

    private static final class SideChild {
        final PhysicsShape shape;
        final Quaterniond rotation;
        final Vector3d centroid;
        final double volume;

        SideChild(PhysicsShape shape, Quaterniond rotation,
                  Vector3d centroid, double volume) {
            this.shape = shape;
            this.rotation = new Quaterniond(rotation);
            this.centroid = new Vector3d(centroid);
            this.volume = volume;
        }
    }

    /**
     * Splits a shape by a local plane.
     *
     * @return both pieces (either may be null when the shape lies on one side)
     *         and the on-plane crossing points
     */
    public static Split split(PhysicsShape shape, Vector3dc planeOrigin, Vector3dc planeNormal) {
        if (shape instanceof CompoundShape compound) {
            return splitCompound(compound, planeOrigin, planeNormal);
        }
        if (shape instanceof PlaneShape) {
            return new Split(null, null, List.of());
        }
        final List<Vector3d> points = localPoints(shape);
        return splitPoints(points, planeOrigin, planeNormal);
    }

    private static Split splitPoints(List<Vector3d> points, Vector3dc planeOrigin,
                                     Vector3dc planeNormal) {
        final double[] distances = new double[points.size()];
        final List<Vector3d> positive = new ArrayList<>();
        final List<Vector3d> negative = new ArrayList<>();
        final List<Vector3d> section = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            final Vector3d p = points.get(i);
            final double d = new Vector3d(p).sub(planeOrigin).dot(planeNormal);
            distances[i] = d;
            if (d >= -EPS) {
                positive.add(new Vector3d(p));
            }
            if (d <= EPS) {
                negative.add(new Vector3d(p));
            }
            if (Math.abs(d) <= EPS) {
                addUnique(section, p);
            }
        }
        for (int i = 0; i < points.size(); i++) {
            final double di = distances[i];
            if (Math.abs(di) <= EPS) {
                continue;
            }
            for (int j = i + 1; j < points.size(); j++) {
                final double dj = distances[j];
                if (Math.abs(dj) <= EPS) {
                    continue;
                }
                if ((di > 0.0 && dj > 0.0) || (di < 0.0 && dj < 0.0)) {
                    continue;
                }
                final double t = di / (di - dj);
                final Vector3d intersection = new Vector3d(points.get(i))
                        .lerp(points.get(j), t);
                positive.add(intersection);
                negative.add(new Vector3d(intersection));
                addUnique(section, intersection);
            }
        }
        final Piece positivePiece = buildPiece(positive);
        final Piece negativePiece = buildPiece(negative);
        return new Split(positivePiece, negativePiece, section);
    }

    private static Piece buildPiece(List<Vector3d> points) {
        if (points.size() < 4) {
            return null;
        }
        final ConvexHullMath.Hull hull = ConvexHullMath.hull(points);
        if (hull == null || hull.volume < MIN_VOLUME) {
            return null;
        }
        final List<Vector3d> centered = new ArrayList<>(hull.vertices.size());
        for (Vector3d v : hull.vertices) {
            centered.add(new Vector3d(v).sub(hull.centroid));
        }
        return new Piece(new ConvexHullShape(centered), hull.centroid, hull.volume);
    }

    private static Split splitCompound(CompoundShape compound, Vector3dc planeOrigin,
                                       Vector3dc planeNormal) {
        final List<SideChild> positiveChildren = new ArrayList<>();
        final List<SideChild> negativeChildren = new ArrayList<>();
        final List<Vector3d> section = new ArrayList<>();

        for (CompoundShape.Child child : compound.children()) {
            final Transform3d transform = child.transform();
            final Vector3d childOrigin = transform.inverseTransformPoint(planeOrigin);
            final Vector3d childNormal = transform.inverseTransformDirection(planeNormal);
            final Split childSplit = split(child.shape(), childOrigin, childNormal);

            for (Vector3d point : childSplit.section) {
                addUnique(section, transform.transformPoint(point));
            }
            if (childSplit.positive != null) {
                positiveChildren.add(new SideChild(
                        childSplit.positive.shape, transform.rotation(),
                        transform.transformPoint(childSplit.positive.centroid),
                        childSplit.positive.volume));
            }
            if (childSplit.negative != null) {
                negativeChildren.add(new SideChild(
                        childSplit.negative.shape, transform.rotation(),
                        transform.transformPoint(childSplit.negative.centroid),
                        childSplit.negative.volume));
            }
        }

        return new Split(buildCompoundPiece(positiveChildren),
                buildCompoundPiece(negativeChildren), section);
    }

    private static Piece buildCompoundPiece(List<SideChild> children) {
        if (children.isEmpty()) {
            return null;
        }
        double totalVolume = 0.0;
        final Vector3d combined = new Vector3d();
        for (SideChild child : children) {
            totalVolume += child.volume;
            combined.fma(child.volume, child.centroid);
        }
        if (totalVolume < MIN_VOLUME) {
            return null;
        }
        combined.div(totalVolume);

        final List<CompoundShape.Child> result = new ArrayList<>(children.size());
        for (SideChild child : children) {
            final Vector3d translation = new Vector3d(child.centroid).sub(combined);
            result.add(new CompoundShape.Child(child.shape,
                    Transform3d.of(translation, child.rotation)));
        }
        return new Piece(new CompoundShape(result), combined, totalVolume);
    }

    /** Points describing the outer convex geometry of a shape in local space. */
    static List<Vector3d> localPoints(PhysicsShape shape) {
        final List<Vector3d> result = new ArrayList<>();
        collectLocalPoints(shape, result);
        return result;
    }

    private static void collectLocalPoints(PhysicsShape shape, List<Vector3d> result) {
        switch (shape) {
            case BoxShape box -> {
                final Vector3d half = box.halfExtents();
                for (int sx = -1; sx <= 1; sx += 2) {
                    for (int sy = -1; sy <= 1; sy += 2) {
                        for (int sz = -1; sz <= 1; sz += 2) {
                            result.add(new Vector3d(sx * half.x, sy * half.y, sz * half.z));
                        }
                    }
                }
            }
            case ConvexHullShape hull -> {
                for (Vector3d point : hull.points()) {
                    result.add(new Vector3d(point));
                }
            }
            case SphereShape sphere -> {
                final double radius = sphere.radius();
                addSphereSamples(result, Axis.Y, radius, 0.0, 0.0, 5, 8);
            }
            case CapsuleShape capsule -> {
                final double r = capsule.radius();
                final double half = capsule.cylinderHeight() * 0.5;
                final int segments = 12;
                for (int i = 0; i < segments; i++) {
                    final double angle = (Math.PI * 2.0 * i) / segments;
                    addAxisPoint(result, capsule.axis(), angle, r, half);
                    addAxisPoint(result, capsule.axis(), angle, r, -half);
                }
                if (half < 1.0e-9) {
                    addSphereSamples(result, capsule.axis(), r, 0.0, 0.0, 4, 8);
                } else {
                    addHemisphereSamples(result, capsule.axis(), r, half, true, 3, 8);
                    addHemisphereSamples(result, capsule.axis(), r, -half, false, 3, 8);
                }
            }
            case CylinderShape cylinder -> {
                final double r = cylinder.radius();
                final double half = cylinder.height() * 0.5;
                final int segments = 16;
                for (int i = 0; i < segments; i++) {
                    final double angle = (Math.PI * 2.0 * i) / segments;
                    addAxisPoint(result, cylinder.axis(), angle, r, half);
                    addAxisPoint(result, cylinder.axis(), angle, r, -half);
                }
            }
            case CompoundShape compound -> {
                for (CompoundShape.Child child : compound.children()) {
                    final Transform3d transform = child.transform();
                    for (Vector3d point : localPoints(child.shape())) {
                        result.add(transform.transformPoint(point));
                    }
                }
            }
            case PlaneShape ignored -> {
                // Unbounded planes cannot be split into finite convex pieces.
            }
            default -> {
                // Future shape implementations must provide their own point set.
            }
        }
    }

    private static void addSphereSamples(List<Vector3d> result, Axis axis,
                                         double radius, double centerA, double centerB,
                                         int stacks, int segments) {
        // Add the two poles plus latitude rings. Ring angles avoid exact poles
        // so the hull builder never has to merge duplicate points.
        addAxisPoint(result, axis, 0.0, 0.0, radius + centerA + centerB);
        addAxisPoint(result, axis, 0.0, 0.0, -radius + centerA + centerB);
        for (int stack = 1; stack < stacks; stack++) {
            final double phi = Math.PI * stack / stacks;
            final double radial = Math.sin(phi) * radius;
            final double axial = Math.cos(phi) * radius;
            for (int segment = 0; segment < segments; segment++) {
                final double angle = Math.PI * 2.0 * segment / segments;
                addPointAroundAxis(result, axis, angle, radial, axial + centerA + centerB);
            }
        }
    }

    private static void addHemisphereSamples(List<Vector3d> result, Axis axis,
                                             double radius, double center, boolean positiveSide,
                                             int rings, int segments) {
        for (int ring = 1; ring <= rings; ring++) {
            // From the equator towards the pole; the pole itself is added by
            // the caller through addAxisPoint below.
            final double phi = (Math.PI * 0.5 * ring) / (rings + 1);
            final double radial = Math.cos(phi) * radius;
            final double axial = Math.sin(phi) * radius;
            for (int segment = 0; segment < segments; segment++) {
                final double angle = Math.PI * 2.0 * segment / segments;
                addPointAroundAxis(result, axis, angle, radial,
                        center + (positiveSide ? axial : -axial));
            }
        }
        addAxisPoint(result, axis, 0.0, 0.0, center + (positiveSide ? radius : -radius));
    }

    private static void addAxisPoint(List<Vector3d> result, Axis axis,
                                     double angle, double radial, double axial) {
        addPointAroundAxis(result, axis, angle, radial, axial);
    }

    private static void addPointAroundAxis(List<Vector3d> result, Axis axis,
                                           double angle, double radial, double axial) {
        final double a = Math.cos(angle) * radial;
        final double b = Math.sin(angle) * radial;
        switch (axis) {
            case X -> result.add(new Vector3d(axial, a, b));
            case Y -> result.add(new Vector3d(a, axial, b));
            case Z -> result.add(new Vector3d(a, b, axial));
        }
    }

    private static void addUnique(List<Vector3d> list, Vector3d point) {
        for (Vector3d existing : list) {
            if (existing.distanceSquared(point) < 1.0e-12) {
                return;
            }
        }
        list.add(new Vector3d(point));
    }
}
