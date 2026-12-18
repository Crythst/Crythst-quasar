package io.mikaple.crythst.physics.portal;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Small incremental 3D convex hull helper used by the body cutter.
 *
 * <p>Quasar shapes are backend-independent descriptions, so the cutter needs
 * its own face list, volume and volume-centroid calculation for a convex point
 * cloud. Input points may contain duplicates and coplanar points.</p>
 */
final class ConvexHullMath {
    private static final double EPS = 1.0e-7;

    private ConvexHullMath() {
    }

    static final class Hull {
        final List<Vector3d> vertices;
        final double volume;
        final Vector3d centroid;

        Hull(List<Vector3d> vertices, double volume, Vector3d centroid) {
            this.vertices = vertices;
            this.volume = volume;
            this.centroid = centroid;
        }
    }

    private static final class Face {
        final int a;
        final int b;
        final int c;
        final Vector3d normal;

        Face(int a, int b, int c, Vector3d normal) {
            this.a = a;
            this.b = b;
            this.c = c;
            this.normal = normal;
        }
    }

    /** Returns the convex hull, or {@code null} when points are degenerate. */
    static Hull hull(List<Vector3d> input) {
        if (input == null || input.size() < 4) {
            return null;
        }
        final List<Vector3d> pts = deduplicate(input);
        if (pts.size() < 4) {
            return null;
        }

        // Initial simplex: p0, farthest p1, farthest from line p0p1, farthest
        // from plane p0p1p2.
        final int i0 = 0;
        int i1 = -1;
        double best = -1.0;
        for (int i = 1; i < pts.size(); i++) {
            final double d = pts.get(i).distanceSquared(pts.get(i0));
            if (d > best) {
                best = d;
                i1 = i;
            }
        }
        if (i1 < 0 || best < EPS * EPS) {
            return null;
        }
        final Vector3d line = new Vector3d(pts.get(i1)).sub(pts.get(i0));
        int i2 = -1;
        best = -1.0;
        for (int i = 0; i < pts.size(); i++) {
            if (i == i0 || i == i1) {
                continue;
            }
            final Vector3d rel = new Vector3d(pts.get(i)).sub(pts.get(i0));
            final double area = new Vector3d(rel).cross(line).lengthSquared();
            if (area > best) {
                best = area;
                i2 = i;
            }
        }
        if (i2 < 0 || best < EPS * EPS * line.lengthSquared()) {
            return null;
        }
        final Vector3d planeNormal = new Vector3d(pts.get(i1)).sub(pts.get(i0))
                .cross(new Vector3d(pts.get(i2)).sub(pts.get(i0)));
        if (planeNormal.lengthSquared() < EPS * EPS) {
            return null;
        }
        planeNormal.normalize();
        int i3 = -1;
        best = -1.0;
        for (int i = 0; i < pts.size(); i++) {
            if (i == i0 || i == i1 || i == i2) {
                continue;
            }
            final double d = Math.abs(new Vector3d(pts.get(i)).sub(pts.get(i0)).dot(planeNormal));
            if (d > best) {
                best = d;
                i3 = i;
            }
        }
        if (i3 < 0 || best < EPS) {
            return null;
        }

        final Vector3d interior = new Vector3d(pts.get(i0))
                .add(pts.get(i1))
                .add(pts.get(i2))
                .add(pts.get(i3))
                .mul(0.25);

        final List<Face> faces = new ArrayList<>();
        addFace(faces, i0, i1, i2, pts, interior);
        addFace(faces, i0, i1, i3, pts, interior);
        addFace(faces, i0, i2, i3, pts, interior);
        addFace(faces, i1, i2, i3, pts, interior);

        final Set<Integer> initial = new HashSet<>();
        initial.add(i0);
        initial.add(i1);
        initial.add(i2);
        initial.add(i3);

        for (int i = 0; i < pts.size(); i++) {
            if (initial.contains(i)) {
                continue;
            }
            final Vector3d p = pts.get(i);
            final List<Face> visible = new ArrayList<>();
            for (Face face : faces) {
                final Vector3d rel = new Vector3d(p).sub(pts.get(face.a));
                if (face.normal.dot(rel) > EPS) {
                    visible.add(face);
                }
            }
            if (visible.isEmpty()) {
                continue;
            }

            // Undirected edge counts among visible faces identify the horizon.
            final Map<Long, Integer> edgeCounts = new HashMap<>();
            final Map<Long, int[]> edgeDirections = new HashMap<>();
            for (Face face : visible) {
                collectEdge(face.a, face.b, edgeCounts, edgeDirections);
                collectEdge(face.b, face.c, edgeCounts, edgeDirections);
                collectEdge(face.c, face.a, edgeCounts, edgeDirections);
            }
            faces.removeAll(visible);
            final Set<Long> horizonAdded = new HashSet<>();
            for (Map.Entry<Long, Integer> entry : edgeCounts.entrySet()) {
                if (entry.getValue() != 1) {
                    continue;
                }
                final long key = entry.getKey();
                if (!horizonAdded.add(key)) {
                    continue;
                }
                final int[] edge = edgeDirections.get(key);
                addFace(faces, edge[0], edge[1], i, pts, interior);
            }
        }

        if (faces.size() < 4) {
            return null;
        }

        final Set<Integer> used = new HashSet<>();
        double signedVolume = 0.0;
        final Vector3d centroidNumerator = new Vector3d();
        for (Face face : faces) {
            final Vector3d a = pts.get(face.a);
            final Vector3d b = pts.get(face.b);
            final Vector3d c = pts.get(face.c);
            used.add(face.a);
            used.add(face.b);
            used.add(face.c);
            final Vector3d cross = new Vector3d(b).cross(c);
            final double tetVolume = a.dot(cross) / 6.0;
            signedVolume += tetVolume;
            centroidNumerator.add(
                    new Vector3d(a).add(b).add(c).mul(tetVolume * 0.25));
        }
        if (Math.abs(signedVolume) < 1.0e-10) {
            return null;
        }
        final Vector3d centroid = new Vector3d(centroidNumerator).div(signedVolume);
        final double volume = Math.abs(signedVolume);
        final List<Vector3d> vertices = new ArrayList<>(used.size());
        for (int index : used) {
            vertices.add(new Vector3d(pts.get(index)));
        }
        return new Hull(vertices, volume, centroid);
    }

    private static void collectEdge(int a, int b, Map<Long, Integer> counts,
                                    Map<Long, int[]> directions) {
        final long key = key(a, b);
        counts.merge(key, 1, Integer::sum);
        directions.putIfAbsent(key, new int[]{a, b});
    }

    private static long key(int a, int b) {
        final int hi = Math.min(a, b);
        final int lo = Math.max(a, b);
        return (((long) hi) << 32) | (lo & 0xffffffffL);
    }

    private static void addFace(List<Face> faces, int a, int b, int c,
                                List<Vector3d> pts, Vector3d interior) {
        final Vector3d pa = pts.get(a);
        final Vector3d pb = pts.get(b);
        final Vector3d pc = pts.get(c);
        final Vector3d normal = new Vector3d(pb).sub(pa)
                .cross(new Vector3d(pc).sub(pa));
        final double len = normal.length();
        if (len < 1.0e-11) {
            return;
        }
        normal.div(len);
        if (normal.dot(new Vector3d(interior).sub(pa)) > 0.0) {
            normal.negate();
            faces.add(new Face(a, c, b, normal));
        } else {
            faces.add(new Face(a, b, c, normal));
        }
    }

    private static List<Vector3d> deduplicate(List<Vector3d> input) {
        final List<Vector3d> result = new ArrayList<>(input.size());
        for (Vector3d p : input) {
            if (p == null || !isFinite(p)) {
                continue;
            }
            boolean duplicate = false;
            for (Vector3d q : result) {
                if (q.distanceSquared(p) < 1.0e-12) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                result.add(new Vector3d(p));
            }
        }
        return result;
    }

    private static boolean isFinite(Vector3dc v) {
        return Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }
}
