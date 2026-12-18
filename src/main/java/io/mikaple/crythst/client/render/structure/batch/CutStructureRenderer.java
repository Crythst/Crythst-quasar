package io.mikaple.crythst.client.render.structure.batch;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.mikaple.crythst.math.Transform3d;
import io.mikaple.crythst.physics.structure.StructureCut;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniondc;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Renders a portal-cut structure by clipping every block's baked quads against
 * the structure-local cut plane and adding a cap polygon on the cut surface.
 * The cap uses the block model's side-texture atlas rectangle.
 */
final class CutStructureRenderer {
    private static final Map<Long, Cached> CACHE = new HashMap<>();

    private CutStructureRenderer() {
    }

    record View(StructureBatchSnapshots.Snapshot snapshot, Transform3d pose, double blockScale,
                CameraRenderState camera) {
    }

    static void submitAll(List<View> views, SubmitNodeCollector collector, net.minecraft.client.Minecraft client) {
        if (views.isEmpty()) {
            return;
        }
        final java.util.Set<Long> live = new java.util.HashSet<>();
        for (View view : views) {
            final StructureCut cut = view.snapshot().cut();
            if (cut == null) {
                continue;
            }
            final long key = view.snapshot().bodyId();
            live.add(key);
            Cached cached = CACHE.get(key);
            if (cached == null || cached.revision != view.snapshot().contentRevision()
                    || cached.blockScale != view.blockScale() || !cached.cut.equals(cut)
                    || cached.minX != view.snapshot().minX() || cached.minY != view.snapshot().minY()
                    || cached.minZ != view.snapshot().minZ() || cached.sizeX != view.snapshot().sizeX()
                    || cached.sizeY != view.snapshot().sizeY() || cached.sizeZ != view.snapshot().sizeZ()) {
                cached = Cached.build(view.snapshot(), cut, view.blockScale());
                CACHE.put(key, cached);
            }
            submit(view, cached, collector);
        }
        CACHE.keySet().removeIf(id -> !live.contains(id));
    }

    private static void submit(View view, Cached cached, SubmitNodeCollector collector) {
        if (cached.layers == null || cached.layers.length == 0) {
            return;
        }
        final Vec3 camera = view.camera().pos;
        final Transform3d pose = view.pose();
        final PoseStack poseStack = new PoseStack();
        poseStack.translate((float) (pose.position().x - camera.x),
                (float) (pose.position().y - camera.y),
                (float) (pose.position().z - camera.z));
        final Quaterniondc rotation = pose.rotation();
        poseStack.rotate(new Quaternionf((float) rotation.x(), (float) rotation.y(),
                (float) rotation.z(), (float) rotation.w()));
        poseStack.scale((float) view.blockScale(), (float) view.blockScale(), (float) view.blockScale());
        for (BlockGeometry.Layer layer : BlockGeometry.LAYERS) {
            final List<Vertex> vertices = cached.layers[layer.index()];
            if (vertices == null || vertices.isEmpty()) {
                continue;
            }
            final java.util.HashMap<Long, Integer> lightCache = new java.util.HashMap<>();
            collector.submitCustomGeometry(poseStack, layer.renderType(), (renderPose, consumer) ->
                    emit(vertices, renderPose, consumer, view, lightCache));
        }
    }

    private static void emit(List<Vertex> vertices, PoseStack.Pose pose, VertexConsumer consumer,
                             View view, Map<Long, Integer> lightCache) {
        final Transform3d transform = view.pose();
        final double scale = view.blockScale();
        final Vector3d world = new Vector3d();
        final Vector3d normal = new Vector3d();
        for (Vertex v : vertices) {
            consumer.addVertex(pose, v.x, v.y, v.z)
                    .setColor(v.color)
                    .setUv(v.u, v.v)
                    .setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(sampleLight(v, transform, scale, world, normal, lightCache))
                    .setNormal(pose, v.nx, v.ny, v.nz);
        }
    }

    private static int sampleLight(Vertex v, Transform3d transform, double scale,
                                   Vector3d world, Vector3d normal, Map<Long, Integer> cache) {
        world.set(v.x * scale, v.y * scale, v.z * scale);
        transform.transformPoint(world, world);
        normal.set(v.nx, v.ny, v.nz);
        transform.transformDirection(normal);
        if (normal.lengthSquared() > 1.0e-12) {
            normal.normalize();
        }
        // Step just outside the surface so a cut cap samples the open side of
        // the plane rather than the solid interior of its own block.
        final double x = world.x() + normal.x() * 0.01;
        final double y = world.y() + normal.y() * 0.01;
        final double z = world.z() + normal.z() * 0.01;
        final long key = net.minecraft.core.BlockPos.asLong(
                (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        Integer cached = cache.get(key);
        final int light;
        if (cached != null) {
            light = cached;
        } else {
            light = BatchedStructureRenderer.lightAt(x, y, z);
            cache.put(key, light);
        }
        return LightCoordsUtil.lightCoordsWithEmission(light, v.emission);
    }

    private record Vertex(float x, float y, float z, float u, float v,
                          float nx, float ny, float nz, int color, int emission) {
    }

    private record PolyVertex(double x, double y, double z, float u, float v) {
    }

    private record SideStyle(float minU, float minV, float maxU, float maxV, int color,
                             int emission, BlockGeometry.Layer layer) {
    }

    private static final class Cached {
        final long revision;
        final double blockScale;
        final StructureCut cut;
        final int minX;
        final int minY;
        final int minZ;
        final int sizeX;
        final int sizeY;
        final int sizeZ;
        final List<Vertex>[] layers;

        private Cached(StructureBatchSnapshots.Snapshot snapshot, StructureCut cut, double scale,
                       List<Vertex>[] layers) {
            this.revision = snapshot.contentRevision();
            this.blockScale = scale;
            this.cut = cut;
            this.minX = snapshot.minX();
            this.minY = snapshot.minY();
            this.minZ = snapshot.minZ();
            this.sizeX = snapshot.sizeX();
            this.sizeY = snapshot.sizeY();
            this.sizeZ = snapshot.sizeZ();
            this.layers = layers;
        }

        @SuppressWarnings("unchecked")
        static Cached build(StructureBatchSnapshots.Snapshot snapshot, StructureCut cut, double scale) {
            final List<Vertex>[] layers = new List[3];
            for (int i = 0; i < layers.length; i++) {
                layers[i] = new ArrayList<>();
            }
            final int minX = snapshot.minX();
            final int minY = snapshot.minY();
            final int minZ = snapshot.minZ();
            for (int y = 0; y < snapshot.sizeY(); y++) {
                for (int z = 0; z < snapshot.sizeZ(); z++) {
                    for (int x = 0; x < snapshot.sizeX(); x++) {
                        final int wx = minX + x;
                        final int wy = minY + y;
                        final int wz = minZ + z;
                        final BlockState state = snapshot.stateAt(wx, wy, wz);
                        if (state == null || state.isAir()) {
                            continue;
                        }
                        final boolean[] side = cellSides(wx, wy, wz, cut);
                        if (!side[0]) {
                            continue;
                        }
                        final boolean partial = !side[1];
                        final BlockGeometry geometry = BlockGeometryCache.get(state);
                        if (geometry.empty) {
                            continue;
                        }
                        for (BlockGeometry.Layer layer : BlockGeometry.LAYERS) {
                            final BlockGeometry.Quads quads = geometry.quads(layer);
                            for (int q = 0; q < quads.quadCount; q++) {
                                final List<PolyVertex> poly = new ArrayList<>(4);
                                final int base = q * 12;
                                final int uvBase = q * 8;
                                for (int i = 0; i < 4; i++) {
                                    poly.add(new PolyVertex(
                                            quads.positions[base + i * 3] + wx,
                                            quads.positions[base + i * 3 + 1] + wy,
                                            quads.positions[base + i * 3 + 2] + wz,
                                            quads.uvs[uvBase + i * 2],
                                            quads.uvs[uvBase + i * 2 + 1]));
                                }
                                final float nx = quads.normals[base];
                                final float ny = quads.normals[base + 1];
                                final float nz = quads.normals[base + 2];
                                final int color = quads.colors[q];
                                final int emission = Math.max(0, Math.min(15,
                                        quads.lightEmission[q]));
                                final List<PolyVertex> clipped = partial ? clip(poly, cut) : poly;
                                if (clipped.size() >= 3) {
                                    emitPolygon(layers[layer.index()], clipped, nx, ny, nz,
                                            color, emission);
                                }
                            }
                        }
                        if (partial) {
                            addCap(layers, geometry, state, wx, wy, wz, cut);
                        }
                    }
                }
            }
            return new Cached(snapshot, cut, scale, layers);
        }
    }

    /** Returns {hasKeptVolume, whollyKeptSide}. */
    private static boolean[] cellSides(int x, int y, int z, StructureCut cut) {
        final double eps = 1.0e-7;
        boolean strictKept = false;
        boolean strictOpposite = false;
        for (int i = 0; i < 8; i++) {
            final double d = cut.signedDistance(new Vector3d(
                    x + ((i & 1) == 0 ? 0.0 : 1.0),
                    y + ((i & 2) == 0 ? 0.0 : 1.0),
                    z + ((i & 4) == 0 ? 0.0 : 1.0)));
            final boolean kept = cut.keepPositive() ? d > eps : d < -eps;
            final boolean opposite = cut.keepPositive() ? d < -eps : d > eps;
            if (kept) strictKept = true;
            if (opposite) strictOpposite = true;
        }
        return new boolean[]{strictKept, strictKept && !strictOpposite};
    }

    private static List<PolyVertex> clip(List<PolyVertex> input, StructureCut cut) {
        final List<PolyVertex> out = new ArrayList<>(input.size() + 2);
        PolyVertex prev = input.get(input.size() - 1);
        boolean prevIn = cut.keeps(prev.x, prev.y, prev.z);
        for (PolyVertex cur : input) {
            final boolean curIn = cut.keeps(cur.x, cur.y, cur.z);
            if (curIn != prevIn) {
                final double dp = cut.signedDistance(new Vector3d(prev.x, prev.y, prev.z));
                final double dc = cut.signedDistance(new Vector3d(cur.x, cur.y, cur.z));
                final double denom = dp - dc;
                final double t = Math.abs(denom) < 1.0e-12 ? 0.0 : dp / denom;
                final double px = prev.x + (cur.x - prev.x) * t;
                final double py = prev.y + (cur.y - prev.y) * t;
                final double pz = prev.z + (cur.z - prev.z) * t;
                out.add(new PolyVertex(px, py, pz,
                        (float) (prev.u + (cur.u - prev.u) * t),
                        (float) (prev.v + (cur.v - prev.v) * t)));
            }
            if (curIn) {
                out.add(cur);
            }
            prev = cur;
            prevIn = curIn;
        }
        return out;
    }

    private static void emitPolygon(List<Vertex> out, List<PolyVertex> poly,
                                    float nx, float ny, float nz, int color, int emission) {
        // Moving-block render types use QUADS. Emit each fan triangle as a
        // degenerate quad (a, b, c, c) so vertex grouping stays aligned.
        final PolyVertex first = poly.get(0);
        for (int i = 1; i < poly.size() - 1; i++) {
            final PolyVertex b = poly.get(i);
            final PolyVertex c = poly.get(i + 1);
            emitVertex(out, first, nx, ny, nz, color, emission);
            emitVertex(out, b, nx, ny, nz, color, emission);
            emitVertex(out, c, nx, ny, nz, color, emission);
            emitVertex(out, c, nx, ny, nz, color, emission);
        }
    }

    private static void emitVertex(List<Vertex> out, PolyVertex p,
                                   float nx, float ny, float nz, int color, int emission) {
        out.add(new Vertex((float) p.x, (float) p.y, (float) p.z, p.u, p.v,
                nx, ny, nz, color, emission));
    }

    private static void addCap(List<Vertex>[] layers, BlockGeometry geometry, BlockState state,
                               int x, int y, int z, StructureCut cut) {
        final SideStyle style = sideStyle(geometry);
        if (style == null) {
            return;
        }
        final Vector3d normal = new Vector3d(cut.normal());
        if (cut.keepPositive()) {
            normal.negate();
        }
        final List<PolyVertex> polygon = capPolygon(x, y, z, cut, normal, style);
        if (polygon.size() < 3) {
            return;
        }
        emitPolygon(layers[style.layer.index()], polygon,
                (float) normal.x, (float) normal.y, (float) normal.z,
                style.color, style.emission);
    }

    private static SideStyle sideStyle(BlockGeometry geometry) {
        SideStyle fallback = null;
        for (BlockGeometry.Layer layer : BlockGeometry.LAYERS) {
            final BlockGeometry.Quads quads = geometry.quads(layer);
            for (int q = 0; q < quads.quadCount; q++) {
                final byte face = quads.faces[q];
                final int uvBase = q * 8;
                float minU = Float.POSITIVE_INFINITY, minV = Float.POSITIVE_INFINITY;
                float maxU = Float.NEGATIVE_INFINITY, maxV = Float.NEGATIVE_INFINITY;
                for (int i = 0; i < 4; i++) {
                    final float u = quads.uvs[uvBase + i * 2];
                    final float v = quads.uvs[uvBase + i * 2 + 1];
                    minU = Math.min(minU, u); maxU = Math.max(maxU, u);
                    minV = Math.min(minV, v); maxV = Math.max(maxV, v);
                }
                final SideStyle style = new SideStyle(minU, minV, maxU, maxV,
                        quads.colors[q], Math.max(0, Math.min(15, quads.lightEmission[q])),
                        layer);
                if (face >= 2 && face <= 5) {
                    return style;
                }
                if (fallback == null) {
                    fallback = style;
                }
            }
        }
        return fallback;
    }

    private static List<PolyVertex> capPolygon(int x, int y, int z, StructureCut cut,
                                               Vector3d outwardNormal, SideStyle style) {
        final List<double[]> points = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            final double px = x + ((i & 1) == 0 ? 0.0 : 1.0);
            final double py = y + ((i & 2) == 0 ? 0.0 : 1.0);
            final double pz = z + ((i & 4) == 0 ? 0.0 : 1.0);
            final double d = cut.signedDistance(new Vector3d(px, py, pz));
            if (Math.abs(d) < 1.0e-7) {
                addUnique(points, new double[]{px, py, pz});
            }
        }
        final int[][] edges = {
                {0, 1}, {2, 3}, {4, 5}, {6, 7}, {0, 2}, {1, 3}, {4, 6}, {5, 7},
                {0, 4}, {1, 5}, {2, 6}, {3, 7}
        };
        for (int[] edge : edges) {
            final double ax = x + ((edge[0] & 1) == 0 ? 0.0 : 1.0);
            final double ay = y + ((edge[0] & 2) == 0 ? 0.0 : 1.0);
            final double az = z + ((edge[0] & 4) == 0 ? 0.0 : 1.0);
            final double bx = x + ((edge[1] & 1) == 0 ? 0.0 : 1.0);
            final double by = y + ((edge[1] & 2) == 0 ? 0.0 : 1.0);
            final double bz = z + ((edge[1] & 4) == 0 ? 0.0 : 1.0);
            final double da = cut.signedDistance(new Vector3d(ax, ay, az));
            final double db = cut.signedDistance(new Vector3d(bx, by, bz));
            if (Math.abs(da) < 1.0e-7 || Math.abs(db) < 1.0e-7 || (da > 0) == (db > 0)) {
                continue;
            }
            final double t = da / (da - db);
            addUnique(points, new double[]{ax + (bx - ax) * t, ay + (by - ay) * t,
                    az + (bz - az) * t});
        }
        if (points.size() < 3) {
            return List.of();
        }
        final Vector3d normal = new Vector3d(outwardNormal).normalize();
        final Vector3d reference = Math.abs(normal.dot(0, 1, 0)) > 0.9
                ? new Vector3d(0, 0, 1) : new Vector3d(0, 1, 0);
        final Vector3d right = new Vector3d(reference).cross(normal).normalize();
        final Vector3d up = new Vector3d(normal).cross(right).normalize();
        final Vector3d centroid = new Vector3d();
        for (double[] p : points) centroid.add(p[0], p[1], p[2]);
        centroid.div(points.size());
        points.sort((a, b) -> Double.compare(
                Math.atan2(dot(a, centroid, up), dot(a, centroid, right)),
                Math.atan2(dot(b, centroid, up), dot(b, centroid, right))));
        double minR = Double.POSITIVE_INFINITY, maxR = Double.NEGATIVE_INFINITY;
        double minU = Double.POSITIVE_INFINITY, maxU = Double.NEGATIVE_INFINITY;
        for (double[] p : points) {
            final double r = dot(p, centroid, right);
            final double u = dot(p, centroid, up);
            minR = Math.min(minR, r); maxR = Math.max(maxR, r);
            minU = Math.min(minU, u); maxU = Math.max(maxU, u);
        }
        final float spanR = style.maxU - style.minU;
        final float spanU = style.maxV - style.minV;
        final List<PolyVertex> result = new ArrayList<>(points.size());
        for (double[] p : points) {
            final double r = dot(p, centroid, right);
            final double u = dot(p, centroid, up);
            final float tu = maxR - minR < 1.0e-9 ? 0.5f
                    : (float) ((r - minR) / (maxR - minR));
            final float tv = maxU - minU < 1.0e-9 ? 0.5f
                    : (float) ((u - minU) / (maxU - minU));
            result.add(new PolyVertex(p[0], p[1], p[2],
                    style.minU + tu * spanR, style.minV + tv * spanU));
        }
        return result;
    }

    private static double dot(double[] point, Vector3dc origin, Vector3dc axis) {
        return (point[0] - origin.x()) * axis.x() + (point[1] - origin.y()) * axis.y()
                + (point[2] - origin.z()) * axis.z();
    }

    private static void addUnique(List<double[]> points, double[] point) {
        for (double[] existing : points) {
            if (Math.abs(existing[0] - point[0]) < 1.0e-8
                    && Math.abs(existing[1] - point[1]) < 1.0e-8
                    && Math.abs(existing[2] - point[2]) < 1.0e-8) {
                return;
            }
        }
        points.add(point);
    }
}
